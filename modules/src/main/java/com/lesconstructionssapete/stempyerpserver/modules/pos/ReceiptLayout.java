package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * A receipt laid out for a thermal printer (docs/ARCHITECTURE.md §33.14): a
 * list of elements the client sends as they are, wrapping only the printer's
 * commands around them (bold, double size, the barcode, the cut). Pure.
 *
 * <ul>
 * <li>A text element is one printed line, already aligned in the printer's
 * columns: {@code columns} characters for a normal line, half as many for a
 * large one (printed at double width and height). Plain spaces only, no
 * trailing ones.</li>
 * <li>The barcode element holds the receipt number, printed as CODE128.</li>
 * <li>{@code plain} is the whole receipt as text, a large line with its
 * characters spaced out (they take two columns on paper) and the barcode as
 * {@code *number*}: what the paper shows, to preview it on a screen or in a
 * test.</li>
 * </ul>
 * Amounts with 2 decimals and the language's decimal mark, no grouping (the
 * columns are narrow); quantities without trailing zeros.
 */
public final class ReceiptLayout {

  public static final int MIN_COLUMNS = 32;
  public static final int MAX_COLUMNS = 64;
  public static final int DEFAULT_COLUMNS = 48;

  private ReceiptLayout() {
  }

  /** The labels a receipt prints, in its language: "receipt.{key}" texts with their {params} filled. */
  public interface Labels {
    String get(String key, Map<String, ?> params);

    default String get(String key) {
      return get(key, Map.of());
    }
  }

  /** @param type "text" or "barcode" */
  public record Element(String type, String text, boolean bold, boolean large) {

    static Element text(String text, boolean bold, boolean large) {
      return new Element("text", stripEnd(text), bold, large);
    }
  }

  public record Layout(int columns, List<Element> elements, String plain) {
  }

  public static Layout of(Receipt r, Labels labels, int columns) {
    if (columns < MIN_COLUMNS || columns > MAX_COLUMNS) {
      throw new IllegalArgumentException("columns " + columns + " outside " + MIN_COLUMNS + "-" + MAX_COLUMNS);
    }
    Writer w = new Writer(columns, ",".equals(decimalMark(r.language())));
    boolean gift = r.kind() == ReceiptKind.GIFT;
    boolean quote = r.kind() == ReceiptKind.QUOTE; // §33.15 step 9c: no payments, nothing to bring back
    if (r.copy()) {
      w.large(labels.get("copy"));
    }
    if (gift) {
      w.large(labels.get("gift"));
    }
    if (quote) {
      w.large(labels.get("quoteTitle"));
    }
    if (r.order() != null) {
      w.large(labels.get(r.order().change() != null ? "orderChangeTitle" : r.order().pickup() != null ? "pickupTitle"
          : r.order().payment() ? "depositTitle" : "orderTitle"));
    }
    if (r.postVoidOf() != null) {
      w.large(labels.get("postVoid"));
    }

    // who sold it
    if (r.company() != null) {
      w.center(r.company().name(), true);
    }
    if (r.company() == null || !r.store().name().equals(r.company().name())) {
      w.center(r.store().name(), r.company() == null);
    }
    r.store().addressLines().forEach(l -> w.center(l, false));
    if (r.company() != null && r.company().phone() != null) {
      w.center(r.company().phone(), false);
    }
    if (r.header() != null) {
      w.center(r.header(), false);
    }
    w.rule();

    // which sale
    w.pair(labels.get(quote ? "quote" : "receipt") + " " + r.receiptNo(), r.completedAt());
    if (r.quoteNo() != null) {
      w.left(labels.get("fromQuote", Map.of("quoteNo", r.quoteNo())));
    }
    if (r.order() != null) { // §33.15 step 9d1: the number the customer comes back with
      w.left(labels.get("customerOrder", Map.of("orderNo", r.order().orderNo())));
      if (!r.order().payment()) {
        w.left(labels.get(r.order().fulfillment() == Fulfillment.DELIVERY ? "orderDelivery" : "orderPickup"));
        r.order().deliveryAddress().forEach(l -> w.left("  " + l));
      }
      if (!r.order().payment() && r.order().requestedDate() != null) {
        w.left(labels.get("orderRequested", Map.of("date", r.order().requestedDate().toString())));
      }
    }
    if (r.postVoidOf() != null) {
      w.left(labels.get("postVoidOf", Map.of("receiptNo", r.postVoidOf())));
    }
    w.left(labels.get("register") + " " + r.registerCode());
    w.left(labels.get("cashier") + " " + r.cashier().name());
    if (r.salesStaff() != null) {
      w.left(labels.get("salesStaff") + " " + r.salesStaff().name());
    }
    if (r.customer() != null) {
      w.left(labels.get("customer") + " " + r.customer().customerNo() + " " + r.customer().name());
    }
    w.rule();

    // what
    boolean orderPayment = !gift && r.order() != null && r.order().payment();
    boolean payment = !gift && r.account() != null && r.account().payment() != null || orderPayment;
    if (payment && !orderPayment) { // a payment on account: no lines
      w.sides(labels.get("accountPayment"), w.money(r.account().payment()), false);
    }
    if (orderPayment) { // a deposit on a customer order (§33.15 step 9d2): no lines
      w.sides(labels.get("orderPayment"), w.money(r.order().deposit()), false);
    }
    for (Receipt.Line l : r.lines()) {
      w.sides(l.description(), gift ? "" : w.money(l.amount()), false);
      // one of the stock unit goes without saying; one bundle doesn't
      boolean one = l.quantity().compareTo(BigDecimal.ONE) == 0 && !l.otherUnit();
      if (gift && !one) {
        w.left("  " + w.quantity(l.quantity()) + " " + l.unitCode());
      } else if (!gift && !one) {
        w.left("  " + w.quantity(l.quantity()) + " " + l.unitCode() + " x " + w.money(l.unitPrice()));
      }
      if (l.isPriceAdjustment()) {
        w.left("  " + labels.get("priceAdjustmentOf", Map.of("receiptNo", String.valueOf(l.returnOf()))));
      } else if (l.returnOf() != null) {
        w.left("  " + labels.get("returnOf", Map.of("receiptNo", l.returnOf())));
      } else if (l.isReturn()) {
        w.left("  " + labels.get("returnNoReceipt"));
      }
      if (l.priceDate() != null) {
        w.left("  " + labels.get("priceDate", Map.of("date", l.priceDate().toString())));
      }
      if (!gift && l.discount() != null) {
        w.sides("  " + discountLabel(labels.get("discount"), l.discountPercent(), w), "-" + w.money(l.discount()),
            false);
      }
    }
    w.rule();

    // how much, and how it was paid
    if (!gift) {
      if (r.discount() != null) {
        w.sides(discountLabel(labels.get("cartDiscount"), r.discountPercent(), w), "-" + w.money(r.discount()),
            false);
      }
      if (!payment) {
        w.sides(labels.get("subtotal"), w.money(r.subtotal()), false);
      }
      for (Receipt.Tax t : r.taxes()) {
        String name = t.registrationNo() == null ? t.label() : t.label() + " " + t.registrationNo();
        w.sides(name, w.money(t.amount()), false);
      }
      if (r.taxExemption() != null) { // the exempted taxes are simply absent: say why
        w.left(labels.get("taxExemption", Map.of("name", r.taxExemption().name())));
        if (r.taxExemption().number() != null) {
          w.left("  " + labels.get("taxExemptionNumber", Map.of("number", r.taxExemption().number())));
        }
        if (r.taxExemption().holder() != null) {
          w.left("  " + labels.get("taxExemptionHolder", Map.of("holder", r.taxExemption().holder())));
        }
      }
      Receipt.Change change = r.order() == null ? null : r.order().change();
      if (change != null) { // §33.15 step 9f1: what was cancelled, where the deposits went
        if (change.cancelled().signum() != 0) {
          w.sides(labels.get("orderCancelled"), w.money(change.cancelled()), false);
        }
        for (Receipt.Line l : change.cancelledLines()) { // step 9f2: the receipt's lines are those added
          w.left("  " + l.lineNo() + " " + l.description());
        }
        if (change.refunded() != null) {
          w.sides(labels.get("depositRefunded"), w.money(change.refunded()), false);
        }
        if (change.transferOrderNo() != null) {
          w.sides(labels.get("depositTransferred", Map.of("orderNo", change.transferOrderNo())),
              w.money(change.transferred()), false);
        }
      }
      Receipt.Pickup pickup = r.order() == null ? null : r.order().pickup();
      if (pickup != null && pickup.depositApplied().signum() != 0) { // §33.15 step 9e: the deposits pay first
        w.sides(labels.get("pickupInvoiced"), w.money(pickup.invoiced()), false);
        w.sides(labels.get("depositApplied"), "-" + w.money(pickup.depositApplied()), false);
      }
      w.largeSides(labels.get("total"), w.money(r.total()));
      if (quote) { // its prices hold; its taxes are the sale's
        w.rule();
        w.center(labels.get("quoteTerms", Map.of("date", String.valueOf(r.businessDate()))), false);
      }
      for (Receipt.Tender t : r.tenders()) {
        w.sides(t.name(), w.money(t.amount()), false);
        if (t.detail() != null) {
          w.left("  " + t.detail());
        }
      }
      if (!quote && (r.change().signum() != 0
          || r.tenders().stream().anyMatch(t -> t.kind() == TenderKind.CASH))) {
        w.sides(labels.get("change"), w.money(r.change()), true);
      }
      if (!quote && r.cashRounding().signum() != 0) {
        w.sides(labels.get("rounding"), w.money(r.cashRounding()), false);
      }
      w.rule();
      if (r.order() != null && r.order().deposit() != null) { // §33.15 step 9d2: where the order stands
        w.sides(labels.get("deposit"), w.money(r.order().deposit()), false);
        w.sides(labels.get("depositsToDate"), w.money(r.order().depositsToDate()), false);
        w.sides(labels.get("orderBalance"), w.money(r.order().balance()), true);
        w.rule();
      }
      if (r.account() != null) { // on account: what is owed now; a charge's due date and the customer's signature
        if (r.account().dueDate() != null) {
          w.sides(labels.get("accountDue"), r.account().dueDate().toString(), false);
        }
        w.sides(labels.get("accountBalance"), w.money(r.account().balance()), true);
        if (r.account().amount() != null && r.account().amount().signum() > 0) {
          w.signature(labels.get("signature"));
        }
        w.rule();
      }
    }

    // the terms, the store's words, the number to scan back
    if (r.returnPolicy() != null) {
      w.center(r.returnPolicy(), false);
    }
    if (r.footer() != null) {
      w.center(r.footer(), false);
    }
    w.barcode(r.barcode().data());
    if (r.copy()) {
      w.large(labels.get("copy"));
    }
    return w.layout();
  }

  /** "Discount 10 %" with a percentage, "Discount" for an amount. */
  private static String discountLabel(String label, BigDecimal percent, Writer w) {
    return percent == null ? label : label + " " + w.quantity(percent) + " %";
  }

  /** The decimal mark of a receipt's language: "," in French, "." otherwise. */
  static String decimalMark(String language) {
    return "fr".equals(language) ? "," : ".";
  }

  /** Words wrapped to the width; a word longer than the width is cut. Blank lines kept, as the text has them. */
  static List<String> wrap(String text, int width) {
    List<String> out = new ArrayList<>();
    for (String paragraph : text.strip().split("\\R", -1)) {
      StringBuilder line = new StringBuilder();
      for (String word : paragraph.strip().split("\\s+")) {
        if (word.isEmpty()) {
          continue;
        }
        while (word.length() > width) {
          if (line.length() > 0) {
            out.add(line.toString());
            line.setLength(0);
          }
          out.add(word.substring(0, width));
          word = word.substring(width);
        }
        if (line.length() > 0 && line.length() + 1 + word.length() > width) {
          out.add(line.toString());
          line.setLength(0);
        }
        if (line.length() > 0) {
          line.append(' ');
        }
        line.append(word);
      }
      out.add(line.toString());
    }
    return out;
  }

  private static String stripEnd(String s) {
    return s.stripTrailing();
  }

  /** Accumulates the elements and the plain preview; the drawer's slips are written with it too (DrawerSlips). */
  static final class Writer {
    private final int columns;
    private final boolean comma;
    private final List<Element> elements = new ArrayList<>();
    private final StringBuilder plain = new StringBuilder();

    Writer(int columns, boolean comma) {
      this.columns = columns;
      this.comma = comma;
    }

    Layout layout() {
      return new Layout(columns, List.copyOf(elements), plain.toString().stripTrailing());
    }

    String money(BigDecimal amount) {
      String s = amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
      return comma ? s.replace('.', ',') : s;
    }

    String quantity(BigDecimal q) {
      String s = q.stripTrailingZeros().toPlainString();
      return comma ? s.replace('.', ',') : s;
    }

    void add(String text, boolean bold, boolean large) {
      Element e = Element.text(text, bold, large);
      elements.add(e);
      if (large) {
        // printed at double width: each character takes two columns
        StringBuilder doubled = new StringBuilder();
        e.text().chars().forEach(ch -> doubled.append((char) ch).append(' '));
        plain.append(doubled.toString().stripTrailing());
      } else {
        plain.append(e.text());
      }
      plain.append('\n');
    }

    /** Wrapped to the columns; its leading spaces indent every line. */
    void left(String text) {
      int indent = text.length() - text.stripLeading().length();
      for (String line : wrap(text, columns - indent)) {
        add(" ".repeat(indent) + line, false, false);
      }
    }

    /** Both on one line when they fit, else each on its own: the left one, then the right one aligned right. */
    void pair(String left, String right) {
      if (left.length() + 2 + right.length() <= columns) {
        add(left + " ".repeat(columns - left.length() - right.length()) + right, false, false);
      } else {
        left(left);
        add(" ".repeat(Math.max(0, columns - right.length())) + right, false, false);
      }
    }

    void center(String text, boolean bold) {
      center(text, bold, false, columns);
    }

    void large(String text) {
      center(text, true, true, columns / 2);
    }

    private void center(String text, boolean bold, boolean large, int width) {
      for (String line : wrap(text, width)) {
        add(" ".repeat((width - line.length()) / 2) + line, bold, large);
      }
    }

    /** The left text wrapped beside the right one, right-aligned on its first line. */
    void sides(String left, String right, boolean bold) {
      sides(left, right, bold, false, columns);
    }

    void largeSides(String left, String right) {
      sides(left, right, true, true, columns / 2);
    }

    private void sides(String left, String right, boolean bold, boolean large, int width) {
      if (right.isEmpty()) {
        for (String line : wrap(left, width)) {
          add(line, bold, large);
        }
        return;
      }
      // at least two spaces before the right text, so a number ending the left one stays apart; the left
      // text's leading spaces indent every line of it
      int indent = left.length() - left.stripLeading().length();
      String pad = " ".repeat(indent);
      List<String> lines = wrap(left, Math.max(1, width - right.length() - 2 - indent));
      String first = pad + lines.get(0);
      add(first + " ".repeat(width - first.length() - right.length()) + right, bold, large);
      for (String line : lines.subList(1, lines.size())) {
        add(pad + line, bold, large);
      }
    }

    void rule() {
      add("-".repeat(columns), false, false);
    }

    /** Room to sign, then the label and a line to the paper's edge. */
    void signature(String label) {
      add("", false, false);
      add("", false, false);
      add(label + " " + "_".repeat(Math.max(1, columns - label.length() - 1)), false, false);
    }

    void barcode(String data) {
      elements.add(new Element("barcode", data, false, false));
      String shown = "*" + data + "*";
      plain.append(" ".repeat(Math.max(0, (columns - shown.length()) / 2))).append(shown).append('\n');
    }
  }
}
