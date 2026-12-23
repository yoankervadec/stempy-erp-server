package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.CountedTender;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredCount;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredMovement;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredSession;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.TillRegister;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;

/**
 * What the drawer routes answer (docs/ARCHITECTURE.md §33.3), and how they
 * are built from what is stored. Pure. Amounts in the base currency, with 2
 * decimals.
 */
final class DrawerViews {

  private DrawerViews() {
  }

  record Ref(long id, String code, String name) {
  }

  record EmployeeRef(long id, String employeeNo, String name) {
  }

  /** An open session, as GET /pos/drawer shows it. */
  record SessionSummary(long id, String sessionNo, LocalDate businessDate, Instant openedAt, EmployeeRef openedBy,
      BigDecimal openingFloat) {
  }

  /**
   * GET /pos/drawer, and POST /pos/drawer/open's answer: the till's register,
   * its open session (null: none), and what the last session left in the
   * drawer (the float to count).
   */
  record DrawerState(Ref register, boolean hasCashDrawer, Ref store, SessionSummary session,
      BigDecimal lastClosingFloat, List<FieldError> warnings) {
  }

  record MovementView(long id, long sessionId, String movementNo, CashMovementKind kind, BigDecimal amount,
      Long accountId, String reasonCode, String note, EmployeeRef employee, EmployeeRef approvedBy,
      Instant createdAt, Long journalEntryId) {
  }

  record Totals(int drops, BigDecimal dropTotal, int paidIns, BigDecimal paidInTotal, int paidOuts,
      BigDecimal paidOutTotal, int noSales) {
  }

  /**
   * The session's completed carts (§33.15 step 4d): how many, their total,
   * the change given and the cash rounding; of them (step 5b), the returns
   * and exchanges (what their returned lines gave back, below zero) and the
   * post-voids (their totals, below zero); and (step 5c) those with price
   * adjustments (what those lines gave back, below zero). Step 7d: the
   * carts with something on account and what they charged to it (less
   * what returns gave back to it), and the payments on account, which are
   * not sales: counted in neither transactions nor total. Step 8b: the
   * carts with a tax exemption and their amount before tax (what was sold
   * without the exempted taxes). Step 9d2: the deposits taken on customer
   * orders (at taking or later), which are not sales either; the order carts
   * and the carts paying on an order count in neither transactions nor total,
   * their change and cash rounding do. Step 9e: the pickups of customer
   * orders, counted in neither transactions nor total either: how many,
   * what their invoices came to and what the orders' deposits paid of it
   * (the rest is in the tenders, or on account). Step 9f1: the deposits
   * customer order changes gave back in tenders (how many, how much, above
   * zero); the change carts count in neither transactions nor total.
   */
  record Sales(int transactions, BigDecimal total, BigDecimal changeGiven, BigDecimal cashRounding, Count returns,
      Count postVoids, Count priceAdjustments, Count onAccount, Count accountPayments, Count taxExempt,
      Count deposits, Pickups pickups, Count depositRefunds) {
  }

  /** The pickups of a session: how many, their invoices' total, and what deposits paid of it. */
  record Pickups(int transactions, BigDecimal total, BigDecimal depositApplied) {

    static final Pickups NONE = new Pickups(0, BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2));
  }

  /** How many, and their amount. */
  record Count(int transactions, BigDecimal total) {

    static final Count NONE = new Count(0, BigDecimal.ZERO.setScale(2));
  }

  /**
   * What the session's completed carts took. {@code byTender}: tender type id
   * -> what was handed over in it; {@code cash}: the cash tenders' less the
   * change, what the drawer holds of them.
   */
  record Takings(Sales sales, Map<Long, BigDecimal> byTender, BigDecimal cash) {

    static final Takings NONE = new Takings(new Sales(0, BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2),
        BigDecimal.ZERO.setScale(2), Count.NONE, Count.NONE, Count.NONE, Count.NONE, Count.NONE,
        Count.NONE, Count.NONE, Pickups.NONE, Count.NONE), Map.of(),
        BigDecimal.ZERO.setScale(2));

    BigDecimal of(long tenderTypeId) {
      return money(byTender.getOrDefault(tenderTypeId, BigDecimal.ZERO));
    }
  }

  /** A counted tender: counted and overShort null on an X report. */
  record TenderLine(long tenderTypeId, String code, String name, TenderKind kind, BigDecimal expected,
      BigDecimal counted, BigDecimal overShort) {
  }

  /**
   * An X report (an open session so far, report "X") or a Z report (a closed
   * one, "Z"). The cash figures past cashExpected are null on an X report.
   */
  record Report(String report, long sessionId, String sessionNo, SessionStatus status, Ref register, Ref store,
      LocalDate businessDate, Instant openedAt, EmployeeRef openedBy, Instant closedAt, EmployeeRef closedBy,
      BigDecimal openingFloat, BigDecimal floatFromSafe, List<MovementView> movements, Totals totals, Sales sales,
      List<TenderLine> tenders, BigDecimal cashExpected, BigDecimal cashCounted, BigDecimal cashOverShort,
      BigDecimal closingFloat, BigDecimal cashToSafe, Long openingJournalEntryId, Long closingJournalEntryId) {
  }

  // ---- building ----

  static BigDecimal money(BigDecimal amount) {
    return amount == null ? null : amount.setScale(2, RoundingMode.HALF_UP);
  }

  static EmployeeRef employee(Map<Long, Employee> employees, Long id) {
    if (id == null) {
      return null;
    }
    Employee e = employees.get(id);
    return e == null ? new EmployeeRef(id, null, null) : new EmployeeRef(id, e.employeeNo(), e.name());
  }

  static Ref register(TillRegister r) {
    return new Ref(r.id(), r.code(), r.name());
  }

  static Ref store(TillRegister r) {
    return new Ref(r.storeId(), r.storeCode(), r.storeName());
  }

  static SessionSummary summary(StoredSession s, TillRegister r, Map<Long, Employee> employees) {
    return new SessionSummary(s.id(), SessionJournal.sessionNo(r.code(), s.sessionNo()), s.businessDate(),
        s.openedAt(), employee(employees, s.openedByEmployeeId()), money(s.openingFloat()));
  }

  static MovementView movement(StoredMovement m, StoredSession s, TillRegister r, Map<Long, Employee> employees) {
    return new MovementView(m.id(), s.id(), SessionJournal.movementNo(SessionJournal.sessionNo(r.code(),
        s.sessionNo()), m.movementNo()), m.kind(), money(m.amount()), m.glAccountId(), m.reasonCode(), m.note(),
        employee(employees, m.employeeId()), m.approvedByEmployeeId() == null ? null
            : employee(employees, m.approvedByEmployeeId()), m.createdAt(), m.journalEntryId());
  }

  /** What the session's completed carts took, from what was loaded. */
  static Takings takings(PosCheckoutRepository.SessionSales sales,
      Map<Long, PosCheckoutRepository.TenderTaking> byTender) {
    Map<Long, BigDecimal> amounts = new java.util.LinkedHashMap<>();
    BigDecimal cash = BigDecimal.ZERO;
    for (PosCheckoutRepository.TenderTaking t : byTender.values()) {
      amounts.put(t.tenderTypeId(), t.amount());
      if (t.kind() == TenderKind.CASH) {
        cash = cash.add(t.amount());
      }
    }
    return new Takings(new Sales(sales.transactions(), money(sales.total()), money(sales.changeGiven()),
        money(sales.cashRounding()), new Count(sales.returns(), money(sales.returnsTotal())),
        new Count(sales.postVoids(), money(sales.postVoidsTotal())), new Count(sales.priceAdjustments(),
            money(sales.priceAdjustmentsTotal())), new Count(sales.onAccount(), money(sales.onAccountTotal())),
        new Count(sales.accountPayments(), money(sales.accountPaymentsTotal())),
        new Count(sales.taxExempt(), money(sales.taxExemptTotal())),
        new Count(sales.deposits(), money(sales.depositsTotal())),
        new Pickups(sales.pickups(), money(sales.pickupsTotal()), money(sales.pickupsDepositApplied())),
        new Count(sales.depositRefunds(), money(sales.depositRefundsTotal()))),
        Map.copyOf(amounts),
        money(cash.subtract(sales.changeGiven())));
  }

  /**
   * The cash the drawer should hold now: the opening float, plus what was
   * paid in and the cash the completed carts kept, less what was paid out or
   * dropped.
   */
  static BigDecimal expectedCash(BigDecimal openingFloat, List<StoredMovement> movements, Takings takings) {
    return money(expectedCash(openingFloat, movements).add(takings.cash()));
  }

  /** The float and the movements alone. */
  static BigDecimal expectedCash(BigDecimal openingFloat, List<StoredMovement> movements) {
    BigDecimal cash = openingFloat;
    for (StoredMovement m : movements) {
      cash = switch (m.kind()) {
        case PAID_IN -> cash.add(m.amount());
        case PAID_OUT, DROP -> cash.subtract(m.amount());
        case NO_SALE -> cash;
      };
    }
    return money(cash);
  }

  /**
   * The report of a session: X while it is open, Z once closed. For an open
   * session, {@code tenders} are the tender types counted now, each expected
   * at what the completed carts took in it, but cash (the first cash tender
   * type takes the expected cash).
   */
  static Report report(StoredSession s, TillRegister r, List<StoredMovement> movements, List<StoredCount> counts,
      List<CountedTender> tenders, Takings takings, Map<Long, Employee> employees) {
    boolean closed = s.status() == SessionStatus.CLOSED;
    String no = SessionJournal.sessionNo(r.code(), s.sessionNo());
    List<MovementView> views = movements.stream().map(m -> movement(m, s, r, employees)).toList();
    Totals totals = totals(movements);
    List<TenderLine> lines = new ArrayList<>();
    if (closed) {
      Map<Long, CountedTender> byId = new java.util.HashMap<>();
      tenders.forEach(t -> byId.put(t.id(), t));
      for (StoredCount c : counts) {
        CountedTender t = byId.get(c.tenderTypeId());
        lines.add(new TenderLine(c.tenderTypeId(), t == null ? null : t.code(), t == null ? null : t.name(),
            t == null ? null : t.kind(), money(c.expected()), money(c.counted()), money(c.overShort())));
      }
    } else {
      BigDecimal cash = expectedCash(s.openingFloat(), movements, takings);
      boolean cashTaken = false;
      for (CountedTender t : tenders) {
        if (t.kind() == TenderKind.CASH && !r.hasCashDrawer()) {
          continue;
        }
        BigDecimal expected = t.kind() == TenderKind.CASH ? BigDecimal.ZERO.setScale(2) : takings.of(t.id());
        if (t.kind() == TenderKind.CASH && !cashTaken) {
          expected = cash;
          cashTaken = true;
        }
        lines.add(new TenderLine(t.id(), t.code(), t.name(), t.kind(), expected, null, null));
      }
    }
    BigDecimal cashExpected = closed ? money(s.cashExpected()) : r.hasCashDrawer()
        ? expectedCash(s.openingFloat(), movements, takings) : null;
    BigDecimal toSafe = closed && s.cashCounted() != null && s.closingFloat() != null
        ? money(s.cashCounted().subtract(s.closingFloat())) : null;
    return new Report(closed ? "Z" : "X", s.id(), no, s.status(), register(r), store(r), s.businessDate(),
        s.openedAt(), employee(employees, s.openedByEmployeeId()), s.closedAt(),
        employee(employees, s.closedByEmployeeId()), money(s.openingFloat()), money(s.floatFromSafe()), views,
        totals, takings.sales(), List.copyOf(lines), cashExpected, money(s.cashCounted()), money(s.cashOverShort()),
        money(s.closingFloat()), toSafe, s.openingJournalEntryId(), s.closingJournalEntryId());
  }

  private static Totals totals(List<StoredMovement> movements) {
    int drops = 0, paidIns = 0, paidOuts = 0, noSales = 0;
    BigDecimal drop = BigDecimal.ZERO, in = BigDecimal.ZERO, out = BigDecimal.ZERO;
    for (StoredMovement m : movements) {
      switch (m.kind()) {
        case DROP -> {
          drops++;
          drop = drop.add(m.amount());
        }
        case PAID_IN -> {
          paidIns++;
          in = in.add(m.amount());
        }
        case PAID_OUT -> {
          paidOuts++;
          out = out.add(m.amount());
        }
        case NO_SALE -> noSales++;
      }
    }
    return new Totals(drops, money(drop), paidIns, money(in), paidOuts, money(out), noSales);
  }
}
