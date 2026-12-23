package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * A receipt as the till prints it (docs/ARCHITECTURE.md §33.14): what it
 * says, in its language, without layout. ReceiptLayout lays it out in lines
 * for the printer. Amounts in the transaction's currency (the base one). A
 * gift receipt has no prices: the line amounts, the discounts, the totals, the
 * taxes and the tenders are null or empty.
 *
 * @param copy        an earlier print of this kind exists: the paper says "COPY"
 * @param completedAt the local date and time in the company's time zone ("2026-12-16 14:05")
 * @param customer    null for the store's walk-in customer
 * @param salesStaff  null when it is the cashier
 * @param header      the store's receipt header in the receipt's language, null for none
 * @param footer      likewise
 * @param discount    what the sale's own discount took off (§32.5), null for none
 * @param discountPercent the sale's discount as a percentage, null when given as an amount
 * @param subtotal    after every discount
 * @param account     a sale on account's, or a payment on account's; null otherwise, and on a gift receipt
 * @param quoteNo     a sale's: the quote it came from (§33.15 step 9c); null otherwise. A QUOTE's own number
 *                    is its receiptNo, its date and time completedAt, who saved it the cashier
 * @param order       the customer order the cart took (§33.15 step 9d1); null for anything else
 */
public record Receipt(String receiptNo, ReceiptKind kind, boolean copy, String language, String currencyCode,
    Company company, Store store, String registerCode, String sessionNo, LocalDate businessDate,
    String completedAt, Person cashier, Person salesStaff, Party customer, List<Line> lines,
    BigDecimal discountPercent, BigDecimal discount, BigDecimal subtotal,
    List<Tax> taxes, BigDecimal total, List<Tender> tenders, BigDecimal paid, BigDecimal change,
    BigDecimal cashRounding, String header, String footer, String returnPolicy, Barcode barcode,
    String postVoidOf, Account account, TaxExemption taxExemption, String quoteNo, CustomerOrder order) {

  /** Not a customer order. */
  public Receipt(String receiptNo, ReceiptKind kind, boolean copy, String language, String currencyCode,
      Company company, Store store, String registerCode, String sessionNo, LocalDate businessDate,
      String completedAt, Person cashier, Person salesStaff, Party customer, List<Line> lines,
      BigDecimal discountPercent, BigDecimal discount, BigDecimal subtotal,
      List<Tax> taxes, BigDecimal total, List<Tender> tenders, BigDecimal paid, BigDecimal change,
      BigDecimal cashRounding, String header, String footer, String returnPolicy, Barcode barcode,
      String postVoidOf, Account account, TaxExemption taxExemption, String quoteNo) {
    this(receiptNo, kind, copy, language, currencyCode, company, store, registerCode, sessionNo, businessDate,
        completedAt, cashier, salesStaff, customer, lines, discountPercent, discount, subtotal, taxes, total,
        tenders, paid, change, cashRounding, header, footer, returnPolicy, barcode, postVoidOf, account,
        taxExemption, quoteNo, null);
  }

  /**
   * A customer order (§33.15 step 9d1): its number, picked up or delivered
   * (and where), and when the customer wants it (null: not said). Step 9d2:
   * payment true for a cart paying on the order (no lines), the deposit this
   * receipt took, the order's deposits up to it and what is left to pay on
   * the order then (all three null when no deposit was taken). Step 9e: a
   * pickup's figures, null for any other receipt. Step 9f1: a change's
   * figures, null for any other receipt.
   */
  public record CustomerOrder(String orderNo, Fulfillment fulfillment, LocalDate requestedDate,
      List<String> deliveryAddress, boolean payment, BigDecimal deposit, BigDecimal depositsToDate,
      BigDecimal balance, Pickup pickup, Change change) {
  }

  /**
   * A change of a customer order (§33.15 steps 9f1, 9f2): what its cancelled
   * lines came to (taxes in), and what the order's deposits gave back:
   * refunded (in the receipt's tenders) or transferred to another order (its
   * number); null when nothing was. cancelledLines: with lines of its own
   * (added to the order), the order's lines it cancelled; else empty, they
   * are the receipt's lines.
   */
  public record Change(BigDecimal cancelled, BigDecimal refunded, String transferOrderNo,
      BigDecimal transferred, List<Line> cancelledLines) {

    public Change {
      cancelledLines = cancelledLines == null ? List.of() : List.copyOf(cancelledLines);
    }
  }

  /**
   * A pickup of a customer order (§33.15 step 9e): what its invoices came to
   * (the receipt's total), what the order's deposits paid of it, and what
   * was left to pay (paid, or on account).
   */
  public record Pickup(BigDecimal invoiced, BigDecimal depositApplied, BigDecimal due) {
  }

  /** Not from a quote. */
  public Receipt(String receiptNo, ReceiptKind kind, boolean copy, String language, String currencyCode,
      Company company, Store store, String registerCode, String sessionNo, LocalDate businessDate,
      String completedAt, Person cashier, Person salesStaff, Party customer, List<Line> lines,
      BigDecimal discountPercent, BigDecimal discount, BigDecimal subtotal,
      List<Tax> taxes, BigDecimal total, List<Tender> tenders, BigDecimal paid, BigDecimal change,
      BigDecimal cashRounding, String header, String footer, String returnPolicy, Barcode barcode,
      String postVoidOf, Account account, TaxExemption taxExemption) {
    this(receiptNo, kind, copy, language, currencyCode, company, store, registerCode, sessionNo, businessDate,
        completedAt, cashier, salesStaff, customer, lines, discountPercent, discount, subtotal, taxes, total,
        tenders, paid, change, cashRounding, header, footer, returnPolicy, barcode, postVoidOf, account,
        taxExemption, null);
  }

  /** Without a tax exemption. */
  public Receipt(String receiptNo, ReceiptKind kind, boolean copy, String language, String currencyCode,
      Company company, Store store, String registerCode, String sessionNo, LocalDate businessDate,
      String completedAt, Person cashier, Person salesStaff, Party customer, List<Line> lines,
      BigDecimal discountPercent, BigDecimal discount, BigDecimal subtotal,
      List<Tax> taxes, BigDecimal total, List<Tender> tenders, BigDecimal paid, BigDecimal change,
      BigDecimal cashRounding, String header, String footer, String returnPolicy, Barcode barcode,
      String postVoidOf, Account account) {
    this(receiptNo, kind, copy, language, currencyCode, company, store, registerCode, sessionNo, businessDate,
        completedAt, cashier, salesStaff, customer, lines, discountPercent, discount, subtotal, taxes, total,
        tenders, paid, change, cashRounding, header, footer, returnPolicy, barcode, postVoidOf, account, null);
  }

  /** Without a sale on account. */
  public Receipt(String receiptNo, ReceiptKind kind, boolean copy, String language, String currencyCode,
      Company company, Store store, String registerCode, String sessionNo, LocalDate businessDate,
      String completedAt, Person cashier, Person salesStaff, Party customer, List<Line> lines,
      BigDecimal discountPercent, BigDecimal discount, BigDecimal subtotal,
      List<Tax> taxes, BigDecimal total, List<Tender> tenders, BigDecimal paid, BigDecimal change,
      BigDecimal cashRounding, String header, String footer, String returnPolicy, Barcode barcode,
      String postVoidOf) {
    this(receiptNo, kind, copy, language, currencyCode, company, store, registerCode, sessionNo, businessDate,
        completedAt, cashier, salesStaff, customer, lines, discountPercent, discount, subtotal, taxes, total,
        tenders, paid, change, cashRounding, header, footer, returnPolicy, barcode, postVoidOf, null, null);
  }

  /**
   * The sale's tax exemption (§19.7): its type's name, the certificate's
   * number and whose it is (null: the customer's).
   */
  public record TaxExemption(String name, String number, String holder) {
  }

  /**
   * On account (§33.15 step 7c1), as it stood at completion: what went on the
   * customer's account (below zero when given back to it, step 7c2; null for
   * a payment), when a charge is due (null for what was given back), their
   * balance just after, and a payment on account's amount (step 7d; null for
   * a sale or a return). The paper adds a line for the customer's signature
   * to a charge.
   */
  public record Account(BigDecimal amount, LocalDate dueDate, BigDecimal balance, BigDecimal payment) {

    /** A sale's or a return's: no payment on account. */
    public Account(BigDecimal amount, LocalDate dueDate, BigDecimal balance) {
      this(amount, dueDate, balance, null);
    }
  }

  /** The company as its print settings name it (§29); null fields are left out. */
  public record Company(String name, List<String> addressLines, String phone, String gstNumber,
      String qstNumber) {
  }

  public record Store(String code, String name, List<String> addressLines) {
  }

  public record Person(String employeeNo, String name) {
  }

  public record Party(String customerNo, String name) {
  }

  /**
   * @param unitPrice       what was charged per unit before the discount (an override shows as charged)
   * @param amount          quantity x unit price, before the line's discount
   * @param discountPercent the line's discount as a percentage, null when given as an amount
   * @param discount        what the line's discount took off, null for none
   *                        (unitPrice, amount and discount null on a gift receipt)
   * @param returnOf        a return's: the receipt it was bought on (its amount below zero, no discount);
   *                        null for a sale, or a return without a receipt
   * @param isReturn        goods brought back (§33.10): with a receipt (returnOf) or without one
   * @param isPriceAdjustment money back on a line of the receipt {@code returnOf} whose price dropped since
   *                        (§33.10, step 5c): its amount below zero, its quantity the units held
   * @param priceDate       a sale line's past price: the date its price was taken from; null for today's
   * @param otherUnit       in another unit than the product's stock unit (§33.17): the receipt shows its
   *                        quantity and unit even for one
   */
  public record Line(int lineNo, String productNo, String description, BigDecimal quantity, String unitCode,
      BigDecimal unitPrice, BigDecimal amount, BigDecimal discountPercent, BigDecimal discount, String returnOf,
      boolean isReturn, boolean isPriceAdjustment, LocalDate priceDate, boolean otherUnit) {

    public Line(int lineNo, String productNo, String description, BigDecimal quantity, String unitCode,
        BigDecimal unitPrice, BigDecimal amount, BigDecimal discountPercent, BigDecimal discount, String returnOf,
        boolean isReturn) {
      this(lineNo, productNo, description, quantity, unitCode, unitPrice, amount, discountPercent, discount,
          returnOf, isReturn, false, null, false);
    }
  }

  /**
   * @param code           GST, HST, QST, PST
   * @param label          as the receipt's language names it (TPS, TVQ...)
   * @param registrationNo the company's number for it, null when it has none
   */
  public record Tax(String code, String label, String registrationNo, BigDecimal amount) {
  }

  /** @param detail what identifies the payment ("**** 4242", "No 101"), null for cash */
  public record Tender(String code, String name, TenderKind kind, BigDecimal amount, String detail) {
  }

  /** The receipt number, to scan back at a return (§33.10). */
  public record Barcode(String format, String data) {
  }
}
