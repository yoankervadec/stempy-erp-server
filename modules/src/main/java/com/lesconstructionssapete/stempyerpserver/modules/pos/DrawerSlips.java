package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Count;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.EmployeeRef;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.MovementView;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Pickups;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Ref;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Report;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Sales;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.TenderLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Totals;
import com.lesconstructionssapete.stempyerpserver.modules.pos.ReceiptLayout.Labels;
import com.lesconstructionssapete.stempyerpserver.modules.pos.ReceiptLayout.Layout;
import com.lesconstructionssapete.stempyerpserver.modules.pos.ReceiptLayout.Writer;

/**
 * The drawer's paper (docs/ARCHITECTURE.md §33.15 step 9h), laid out as a
 * receipt is (ReceiptLayout): a cash movement's slip to sign, and the X and Z
 * reports. Pure. Amounts in the base currency.
 */
final class DrawerSlips {

  private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

  private DrawerSlips() {
  }

  /**
   * What every slip is written with.
   *
   * @param company its name; null when unknown
   * @param labels  the "slip.{key}" texts
   * @param comma   whether amounts take a decimal comma
   */
  record Paper(String company, ZoneId zone, Labels labels, boolean comma, int columns) {
  }

  /**
   * A drop's, paid in's or paid out's slip.
   *
   * @param reason the reason's name; null on a drop
   */
  static Layout movement(MovementView m, Ref register, Ref store, String reason, Paper p) {
    Labels labels = p.labels();
    Writer w = new Writer(p.columns(), p.comma());
    w.large(labels.get(switch (m.kind()) {
      case DROP -> "drop";
      case PAID_IN -> "paidIn";
      case PAID_OUT -> "paidOut";
      case NO_SALE -> throw new IllegalArgumentException("a no sale has no slip");
    }));
    heading(w, store, p);
    w.pair(labels.get("movement") + " " + m.movementNo(), time(m.createdAt(), p));
    w.left(labels.get("register") + " " + register.code());
    w.left(labels.get("cashier") + " " + name(m.employee()));
    if (m.approvedBy() != null) {
      w.left(labels.get("approvedBy") + " " + name(m.approvedBy()));
    }
    if (reason != null) {
      w.left(labels.get("reason") + " " + reason);
    }
    if (m.note() != null) {
      w.left(labels.get("note") + " " + m.note());
    }
    w.rule();
    w.largeSides(labels.get("amount"), w.money(m.amount()));
    w.signature(labels.get("signature"));
    return w.layout();
  }

  /** An X report, or a Z report with its signature line. */
  static Layout report(Report r, Instant printedAt, Paper p) {
    Labels labels = p.labels();
    boolean closed = r.closedAt() != null;
    Writer w = new Writer(p.columns(), p.comma());
    w.large(labels.get(closed ? "zReport" : "xReport"));
    heading(w, r.store(), p);
    w.left(labels.get("session") + " " + r.sessionNo());
    w.left(labels.get("register") + " " + r.register().code());
    w.left(labels.get("businessDate") + " " + r.businessDate());
    w.left(labels.get("opened") + " " + time(r.openedAt(), p) + " " + name(r.openedBy()));
    if (closed) {
      w.left(labels.get("closed") + " " + time(r.closedAt(), p) + " " + name(r.closedBy()));
    }
    w.left(labels.get("printed") + " " + time(printedAt, p));
    w.rule();
    sales(w, r.sales(), labels);
    movements(w, r.totals(), labels);
    w.rule();

    for (TenderLine t : r.tenders()) {
      String name = t.name() != null ? t.name() : t.code() != null ? t.code() : String.valueOf(t.tenderTypeId());
      if (closed) {
        w.left(name);
        amount(w, "  " + labels.get("expected"), t.expected());
        amount(w, "  " + labels.get("counted"), t.counted());
        amount(w, "  " + labels.get("overShort"), t.overShort());
      } else {
        amount(w, name + " - " + labels.get("expected"), t.expected());
      }
    }
    if (r.cashExpected() != null) { // a register with a drawer
      w.rule();
      amount(w, labels.get("openingFloat"), r.openingFloat());
      amount(w, labels.get("cashExpected"), r.cashExpected());
      amount(w, labels.get("cashCounted"), r.cashCounted());
      amount(w, labels.get("overShort"), r.cashOverShort());
      amount(w, labels.get("closingFloat"), r.closingFloat());
      amount(w, labels.get("cashToSafe"), r.cashToSafe());
    }
    if (closed) {
      w.signature(labels.get("signature"));
    }
    return w.layout();
  }

  private static void heading(Writer w, Ref store, Paper p) {
    if (p.company() != null) {
      w.center(p.company(), true);
    }
    if (!store.name().equals(p.company())) {
      w.center(store.name(), p.company() == null);
    }
    w.rule();
  }

  /** The sales, then what isn't zero of the rest. */
  private static void sales(Writer w, Sales s, Labels labels) {
    w.sides(counted(labels, "sales", s.transactions()), w.money(s.total()), true);
    count(w, labels, "returns", s.returns());
    count(w, labels, "postVoids", s.postVoids());
    count(w, labels, "priceAdjustments", s.priceAdjustments());
    count(w, labels, "taxExempt", s.taxExempt());
    count(w, labels, "onAccount", s.onAccount());
    count(w, labels, "accountPayments", s.accountPayments());
    count(w, labels, "deposits", s.deposits());
    count(w, labels, "depositRefunds", s.depositRefunds());
    Pickups pickups = s.pickups();
    if (pickups.transactions() > 0) {
      w.sides(counted(labels, "pickups", pickups.transactions()), w.money(pickups.total()), false);
      amount(w, "  " + labels.get("depositApplied"), pickups.depositApplied());
    }
    nonZero(w, labels.get("changeGiven"), s.changeGiven());
    nonZero(w, labels.get("cashRounding"), s.cashRounding());
  }

  private static void movements(Writer w, Totals t, Labels labels) {
    if (t.drops() + t.paidIns() + t.paidOuts() + t.noSales() == 0) {
      return;
    }
    w.rule();
    count(w, labels, "paidIns", new Count(t.paidIns(), t.paidInTotal()));
    count(w, labels, "paidOuts", new Count(t.paidOuts(), t.paidOutTotal()));
    count(w, labels, "drops", new Count(t.drops(), t.dropTotal()));
    if (t.noSales() > 0) {
      w.sides(labels.get("noSales"), String.valueOf(t.noSales()), false);
    }
  }

  private static void count(Writer w, Labels labels, String key, Count c) {
    if (c.transactions() > 0) {
      w.sides(counted(labels, key, c.transactions()), w.money(c.total()), false);
    }
  }

  private static String counted(Labels labels, String key, int count) {
    return labels.get(key) + " (" + count + ")";
  }

  private static void nonZero(Writer w, String label, BigDecimal amount) {
    if (amount.signum() != 0) {
      amount(w, label, amount);
    }
  }

  /** Nothing when the report has no such amount (an X report's count). */
  private static void amount(Writer w, String label, BigDecimal amount) {
    if (amount != null) {
      w.sides(label, w.money(amount), false);
    }
  }

  private static String time(Instant at, Paper p) {
    return LOCAL_TIME.format(at.atZone(p.zone()));
  }

  private static String name(EmployeeRef e) {
    return e == null ? "" : e.name() != null ? e.name() : e.employeeNo() != null ? e.employeeNo()
        : String.valueOf(e.id());
  }
}
