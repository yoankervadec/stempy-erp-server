package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.JournalEntry;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Location;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.Currency;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;

/**
 * A posted sales invoice or credit note (docs/ARCHITECTURE.md §28.12, §35.9):
 * its draft as posting moved it here, keeping its id, with what posting set
 * (number, rate, bill-to copy, journal entry, totals as recalculated). Every
 * field is read-only: what still changes (creditedTotal and CANCELLED, the
 * sales staff on reassignment) is written by those actions, each audited.
 */
public final class PostedSalesInvoice extends StandardEntity {

  public static final EntityDefinition<PostedSalesInvoice> DEF = Entities.defineWithoutDelete(
      "postedSalesInvoice", "posted_sales_invoices", PostedSalesInvoice::new);

  public static final Field<PostedSalesInvoice, String> INVOICE_NO = DEF.string("invoiceNo", "invoice_no",
      i -> i.invoiceNo, (i, v) -> i.invoiceNo = v).readOnly().unique().maxLength(50);
  /** INVOICE or CREDIT_NOTE, chosen on creation (the database default: INVOICE). */
  public static final Field<PostedSalesInvoice, InvoiceKind> KIND = DEF.enumeration("kind", "kind", InvoiceKind.class,
      i -> i.kind, (i, v) -> i.kind = v).readOnly();
  public static final Field<PostedSalesInvoice, InvoiceStatus> STATUS = DEF.enumeration("status", "status",
      InvoiceStatus.class, i -> i.status, (i, v) -> i.status = v).readOnly();
  public static final Field<PostedSalesInvoice, Long> CUSTOMER_ID = DEF.integer("customerId", "customer_id",
      i -> i.customerId, (i, v) -> i.customerId = v).readOnly();
  /** A credit note's invoice, when it credits one: a posted invoice of the same customer and currency. */
  public static final Field<PostedSalesInvoice, Long> CREDITED_INVOICE_ID = DEF.integer("creditedInvoiceId",
      "credited_invoice_id", i -> i.creditedInvoiceId, (i, v) -> i.creditedInvoiceId = v).readOnly();
  public static final Field<PostedSalesInvoice, Long> CURRENCY_ID = DEF.integer("currencyId", "currency_id",
      i -> i.currencyId, (i, v) -> i.currencyId = v).readOnly();
  public static final Field<PostedSalesInvoice, LocalDate> INVOICE_DATE = DEF.date("invoiceDate", "invoice_date",
      i -> i.invoiceDate, (i, v) -> i.invoiceDate = v).readOnly();
  public static final Field<PostedSalesInvoice, LocalDate> DUE_DATE = DEF.date("dueDate", "due_date", i -> i.dueDate,
      (i, v) -> i.dueDate = v).readOnly();
  /** Where the supply is made, as the tax rules name it: "CA-QC". */
  public static final Field<PostedSalesInvoice, String> PLACE_OF_SUPPLY = DEF.string("placeOfSupply", "place_of_supply",
      i -> i.placeOfSupply, (i, v) -> i.placeOfSupply = v).pattern("CA-[A-Z]{2}").maxLength(10).readOnly();
  /**
   * The document's tax exemption (§19.7): a tax exemption type's code; its
   * kinds of tax aren't charged. A new invoice takes its customer's, while it
   * holds on the invoice date; a credit note of an invoice, the invoice's.
   */
  public static final Field<PostedSalesInvoice, String> TAX_EXEMPTION_CODE = DEF.string("taxExemptionCode",
      "tax_exemption_code", i -> i.taxExemptionCode, (i, v) -> i.taxExemptionCode = v).maxLength(20).readOnly();
  /** The exemption certificate's number: required to post when its type says so. */
  public static final Field<PostedSalesInvoice, String> TAX_EXEMPTION_NUMBER = DEF.string("taxExemptionNumber",
      "tax_exemption_number", i -> i.taxExemptionNumber, (i, v) -> i.taxExemptionNumber = v).maxLength(50).readOnly();
  /** Whose certificate it is, when not the customer's (a walk-in at the till); null: the customer. */
  public static final Field<PostedSalesInvoice, String> TAX_EXEMPTION_HOLDER = DEF.string("taxExemptionHolder",
      "tax_exemption_holder", i -> i.taxExemptionHolder, (i, v) -> i.taxExemptionHolder = v).maxLength(255).readOnly();
  /**
   * Where the invoice's stock leaves from, or a credit note's comes back to
   * (§30.8): one location for every inventory line. A new invoice takes the
   * sales setup's default, a credit note its invoice's. Required to post an
   * invoice with inventory lines.
   */
  public static final Field<PostedSalesInvoice, Long> LOCATION_ID = DEF.integer("locationId", "location_id",
      i -> i.locationId, (i, v) -> i.locationId = v).readOnly();
  public static final Field<PostedSalesInvoice, String> CUSTOMER_REFERENCE = DEF.string("customerReference",
      "customer_reference", i -> i.customerReference, (i, v) -> i.customerReference = v).maxLength(50).readOnly();
  /** Who the sale is allocated to (§33.11): each line's, when the line names no one. Required to post. */
  public static final Field<PostedSalesInvoice, Long> SALES_STAFF_ID = DEF.integer("salesStaffId", "sales_staff_id",
      i -> i.salesStaffId, (i, v) -> i.salesStaffId = v).readOnly();
  public static final Field<PostedSalesInvoice, String> NOTES = DEF.string("notes", "notes", i -> i.notes,
      (i, v) -> i.notes = v).maxLength(2000).readOnly();

  /** The invoice's discount, a percentage of the lines' amounts or an amount: one or the other (§32.5). */
  public static final Field<PostedSalesInvoice, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", i -> i.discountPercent, (i, v) -> i.discountPercent = v).scale(2).min("0").max("100").readOnly();
  public static final Field<PostedSalesInvoice, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", i -> i.discountAmount, (i, v) -> i.discountAmount = v).min("0").readOnly();
  public static final Field<PostedSalesInvoice, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", i -> i.discountReasonCode, (i, v) -> i.discountReasonCode = v).maxLength(20).readOnly();

  /** The lines' amounts, after every discount. */
  public static final Field<PostedSalesInvoice, BigDecimal> SUBTOTAL = DEF.amount("subtotal", "subtotal", i -> i.subtotal,
      (i, v) -> i.subtotal = v).readOnly();
  /** What the lines' own discounts took off. */
  public static final Field<PostedSalesInvoice, BigDecimal> LINE_DISCOUNT_TOTAL = DEF.amount("lineDiscountTotal",
      "line_discount_total", i -> i.lineDiscountTotal, (i, v) -> i.lineDiscountTotal = v).readOnly();
  /** What the invoice's discount took off, spread over the lines. */
  public static final Field<PostedSalesInvoice, BigDecimal> ORDER_DISCOUNT_TOTAL = DEF.amount("orderDiscountTotal",
      "order_discount_total", i -> i.orderDiscountTotal, (i, v) -> i.orderDiscountTotal = v).readOnly();
  public static final Field<PostedSalesInvoice, BigDecimal> GST_AMOUNT = DEF.amount("gstAmount", "gst_amount", i -> i.gstAmount,
      (i, v) -> i.gstAmount = v).readOnly();
  public static final Field<PostedSalesInvoice, BigDecimal> HST_AMOUNT = DEF.amount("hstAmount", "hst_amount", i -> i.hstAmount,
      (i, v) -> i.hstAmount = v).readOnly();
  public static final Field<PostedSalesInvoice, BigDecimal> QST_AMOUNT = DEF.amount("qstAmount", "qst_amount", i -> i.qstAmount,
      (i, v) -> i.qstAmount = v).readOnly();
  public static final Field<PostedSalesInvoice, BigDecimal> PST_AMOUNT = DEF.amount("pstAmount", "pst_amount", i -> i.pstAmount,
      (i, v) -> i.pstAmount = v).readOnly();
  public static final Field<PostedSalesInvoice, BigDecimal> TAX_TOTAL = DEF.amount("taxTotal", "tax_total", i -> i.taxTotal,
      (i, v) -> i.taxTotal = v).readOnly();
  public static final Field<PostedSalesInvoice, BigDecimal> TOTAL = DEF.amount("total", "total", i -> i.total,
      (i, v) -> i.total = v).readOnly();
  /** On an invoice: what its posted credit notes credited, at most its total. */
  public static final Field<PostedSalesInvoice, BigDecimal> CREDITED_TOTAL = DEF.amount("creditedTotal",
      "credited_total", i -> i.creditedTotal, (i, v) -> i.creditedTotal = v).readOnly();

  // set at posting (§28.5)
  public static final Field<PostedSalesInvoice, BigDecimal> EXCHANGE_RATE = DEF.exchangeRate("exchangeRate", "exchange_rate",
      i -> i.exchangeRate, (i, v) -> i.exchangeRate = v).readOnly().scale(10);
  public static final Field<PostedSalesInvoice, String> BILL_TO_NAME = DEF.string("billToName", "bill_to_name",
      i -> i.billToName, (i, v) -> i.billToName = v).readOnly();
  public static final Field<PostedSalesInvoice, String> BILL_TO_ADDRESS_LINE1 = DEF.string("billToAddressLine1", "bill_to_address_line1",
      i -> i.billToAddressLine1, (i, v) -> i.billToAddressLine1 = v).readOnly();
  public static final Field<PostedSalesInvoice, String> BILL_TO_ADDRESS_LINE2 = DEF.string("billToAddressLine2", "bill_to_address_line2",
      i -> i.billToAddressLine2, (i, v) -> i.billToAddressLine2 = v).readOnly();
  public static final Field<PostedSalesInvoice, String> BILL_TO_CITY = DEF.string("billToCity", "bill_to_city",
      i -> i.billToCity, (i, v) -> i.billToCity = v).readOnly();
  public static final Field<PostedSalesInvoice, String> BILL_TO_PROVINCE_CODE = DEF.string("billToProvinceCode", "bill_to_province_code",
      i -> i.billToProvinceCode, (i, v) -> i.billToProvinceCode = v).readOnly();
  public static final Field<PostedSalesInvoice, String> BILL_TO_POSTAL_CODE = DEF.string("billToPostalCode", "bill_to_postal_code",
      i -> i.billToPostalCode, (i, v) -> i.billToPostalCode = v).readOnly();
  public static final Field<PostedSalesInvoice, String> BILL_TO_COUNTRY_CODE = DEF.string("billToCountryCode", "bill_to_country_code",
      i -> i.billToCountryCode, (i, v) -> i.billToCountryCode = v).readOnly();
  public static final Field<PostedSalesInvoice, Instant> POSTED_AT = DEF.instant("postedAt", "posted_at",
      i -> i.postedAt, (i, v) -> i.postedAt = v).readOnly();
  public static final Field<PostedSalesInvoice, Long> POSTED_BY = DEF.integer("postedBy", "posted_by", i -> i.postedBy,
      (i, v) -> i.postedBy = v).readOnly();
  /** Who made the sale (§33.11): the user who posted it. */
  public static final Field<PostedSalesInvoice, Long> STAFF_ID = DEF.integer("staffId", "staff_id", i -> i.staffId,
      (i, v) -> i.staffId = v).readOnly();
  public static final Field<PostedSalesInvoice, Long> JOURNAL_ENTRY_ID = DEF.integer("journalEntryId",
      "journal_entry_id", i -> i.journalEntryId, (i, v) -> i.journalEntryId = v).readOnly();

  public static final Relation<PostedSalesInvoice, Customer> CUSTOMER_REL = DEF.manyToOne("customer",
      () -> Customer.DEF, "customer_id");
  public static final Relation<PostedSalesInvoice, Currency> CURRENCY_REL = DEF.manyToOne("currency",
      () -> Currency.DEF, "currency_id");
  public static final Relation<PostedSalesInvoice, PostedSalesInvoice> CREDITED_INVOICE_REL = DEF.manyToOne("creditedInvoice",
      () -> PostedSalesInvoice.DEF, "credited_invoice_id");
  public static final Relation<PostedSalesInvoice, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<PostedSalesInvoice, Location> LOCATION_REL = DEF.manyToOne("location",
      () -> Location.DEF, "location_id");
  public static final Relation<PostedSalesInvoice, PostedSalesInvoiceLine> LINES_REL = DEF.oneToMany("lines",
      () -> PostedSalesInvoiceLine.DEF, "invoice_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4): newest first; amounts in the invoice's currency. */
  static {
    for (Field<PostedSalesInvoice, BigDecimal> f : List.of(SUBTOTAL, GST_AMOUNT, HST_AMOUNT, QST_AMOUNT,
        PST_AMOUNT, TAX_TOTAL, TOTAL, CREDITED_TOTAL, DISCOUNT_AMOUNT, LINE_DISCOUNT_TOTAL, ORDER_DISCOUNT_TOTAL)) {
      f.money(CURRENCY_ID).rounded();
    }
    // Computed on every save; zero until the first lines.
    for (Field<PostedSalesInvoice, BigDecimal> f : List.of(SUBTOTAL, LINE_DISCOUNT_TOTAL, ORDER_DISCOUNT_TOTAL, GST_AMOUNT,
        HST_AMOUNT, QST_AMOUNT, PST_AMOUNT, TAX_TOTAL, TOTAL, CREDITED_TOTAL)) {
      f.defaultValue(BigDecimal.ZERO);
    }
    for (Field<PostedSalesInvoice, ?> f : List.of(DISCOUNT_PERCENT, DISCOUNT_AMOUNT, DISCOUNT_REASON_CODE)) {
      f.quickEntry(false);
    }
    
    KIND.defaultValue(InvoiceKind.INVOICE);
    NOTES.multiline();
    for (Field<PostedSalesInvoice, ?> f : List.of(TAX_EXEMPTION_CODE, TAX_EXEMPTION_NUMBER, TAX_EXEMPTION_HOLDER)) {
      f.quickEntry(false);
    }
    CREDITED_INVOICE_ID.quickEntry(false); // only on a credit note
    BILL_TO_ADDRESS_LINE2.quickEntry(false);
    POSTED_BY.references(() -> User.DEF);
    STAFF_ID.references(() -> User.DEF);
    JOURNAL_ENTRY_ID.references(() -> JournalEntry.DEF);
    DEF.subtitleField(CUSTOMER_REFERENCE)
        .listColumns(INVOICE_NO, KIND, STATUS, CUSTOMER_ID, INVOICE_DATE, DUE_DATE, TOTAL)
        .defaultSort(SortKey.desc(INVOICE_DATE));
  }

  private String invoiceNo;
  private InvoiceKind kind;
  private Long creditedInvoiceId;
  private BigDecimal creditedTotal;
  private InvoiceStatus status;
  private Long customerId;
  private Long currencyId;
  private LocalDate invoiceDate;
  private LocalDate dueDate;
  private String placeOfSupply;
  private String taxExemptionCode;
  private String taxExemptionNumber;
  private String taxExemptionHolder;
  private Long locationId;
  private String customerReference;
  private Long salesStaffId;
  private String notes;
  private BigDecimal discountPercent;
  private BigDecimal discountAmount;
  private String discountReasonCode;
  private BigDecimal subtotal;
  private BigDecimal lineDiscountTotal;
  private BigDecimal orderDiscountTotal;
  private BigDecimal gstAmount;
  private BigDecimal hstAmount;
  private BigDecimal qstAmount;
  private BigDecimal pstAmount;
  private BigDecimal taxTotal;
  private BigDecimal total;
  private BigDecimal exchangeRate;
  private String billToName;
  private String billToAddressLine1;
  private String billToAddressLine2;
  private String billToCity;
  private String billToProvinceCode;
  private String billToPostalCode;
  private String billToCountryCode;
  private Instant postedAt;
  private Long postedBy;
  private Long staffId;
  private Long journalEntryId;
}
