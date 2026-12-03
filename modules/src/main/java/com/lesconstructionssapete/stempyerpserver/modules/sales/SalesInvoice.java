package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.JournalEntry;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.Currency;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A sales invoice's header (docs/ARCHITECTURE.md §28.2). Every amount is
 * money in the invoice's currency, rounded to it, computed by
 * SalesInvoiceService; the posting fields are set by the post action.
 */
public final class SalesInvoice extends StandardEntity {

  public static final EntityDefinition<SalesInvoice> DEF = Entities.define("salesInvoice", "sales_invoices",
      SalesInvoice::new);

  public static final Field<SalesInvoice, String> INVOICE_NO = DEF.string("invoiceNo", "invoice_no",
      i -> i.invoiceNo, (i, v) -> i.invoiceNo = v).readOnly().unique().maxLength(50).filterable().sortable();
  /** INVOICE or CREDIT_NOTE, chosen on creation (the database default: INVOICE). */
  public static final Field<SalesInvoice, InvoiceKind> KIND = DEF.enumeration("kind", "kind", InvoiceKind.class,
      i -> i.kind, (i, v) -> i.kind = v).immutable().filterable();
  public static final Field<SalesInvoice, InvoiceStatus> STATUS = DEF.enumeration("status", "status",
      InvoiceStatus.class, i -> i.status, (i, v) -> i.status = v).readOnly().filterable();
  public static final Field<SalesInvoice, Long> CUSTOMER_ID = DEF.integer("customerId", "customer_id",
      i -> i.customerId, (i, v) -> i.customerId = v).required().filterable();
  /** A credit note's invoice, when it credits one: a posted invoice of the same customer and currency. */
  public static final Field<SalesInvoice, Long> CREDITED_INVOICE_ID = DEF.integer("creditedInvoiceId",
      "credited_invoice_id", i -> i.creditedInvoiceId, (i, v) -> i.creditedInvoiceId = v).filterable();
  public static final Field<SalesInvoice, Long> CURRENCY_ID = DEF.integer("currencyId", "currency_id",
      i -> i.currencyId, (i, v) -> i.currencyId = v).required().filterable();
  public static final Field<SalesInvoice, LocalDate> INVOICE_DATE = DEF.date("invoiceDate", "invoice_date",
      i -> i.invoiceDate, (i, v) -> i.invoiceDate = v).required().filterable().sortable();
  public static final Field<SalesInvoice, LocalDate> DUE_DATE = DEF.date("dueDate", "due_date", i -> i.dueDate,
      (i, v) -> i.dueDate = v).required().filterable().sortable();
  /** Where the supply is made, as the tax rules name it: "CA-QC". */
  public static final Field<SalesInvoice, String> PLACE_OF_SUPPLY = DEF.string("placeOfSupply", "place_of_supply",
      i -> i.placeOfSupply, (i, v) -> i.placeOfSupply = v).pattern("CA-[A-Z]{2}").maxLength(10).filterable();
  public static final Field<SalesInvoice, String> CUSTOMER_REFERENCE = DEF.string("customerReference",
      "customer_reference", i -> i.customerReference, (i, v) -> i.customerReference = v).maxLength(50)
      .filterable();
  public static final Field<SalesInvoice, String> NOTES = DEF.string("notes", "notes", i -> i.notes,
      (i, v) -> i.notes = v).maxLength(2000);

  public static final Field<SalesInvoice, BigDecimal> SUBTOTAL = DEF.decimal("subtotal", "subtotal", i -> i.subtotal,
      (i, v) -> i.subtotal = v).readOnly().sortable();
  public static final Field<SalesInvoice, BigDecimal> GST_AMOUNT = DEF.decimal("gstAmount", "gst_amount", i -> i.gstAmount,
      (i, v) -> i.gstAmount = v).readOnly().sortable();
  public static final Field<SalesInvoice, BigDecimal> HST_AMOUNT = DEF.decimal("hstAmount", "hst_amount", i -> i.hstAmount,
      (i, v) -> i.hstAmount = v).readOnly().sortable();
  public static final Field<SalesInvoice, BigDecimal> QST_AMOUNT = DEF.decimal("qstAmount", "qst_amount", i -> i.qstAmount,
      (i, v) -> i.qstAmount = v).readOnly().sortable();
  public static final Field<SalesInvoice, BigDecimal> PST_AMOUNT = DEF.decimal("pstAmount", "pst_amount", i -> i.pstAmount,
      (i, v) -> i.pstAmount = v).readOnly().sortable();
  public static final Field<SalesInvoice, BigDecimal> TAX_TOTAL = DEF.decimal("taxTotal", "tax_total", i -> i.taxTotal,
      (i, v) -> i.taxTotal = v).readOnly().sortable();
  public static final Field<SalesInvoice, BigDecimal> TOTAL = DEF.decimal("total", "total", i -> i.total,
      (i, v) -> i.total = v).readOnly().sortable();
  /** On an invoice: what its posted credit notes credited, at most its total. */
  public static final Field<SalesInvoice, BigDecimal> CREDITED_TOTAL = DEF.decimal("creditedTotal",
      "credited_total", i -> i.creditedTotal, (i, v) -> i.creditedTotal = v).readOnly();

  // set at posting (§28.5)
  public static final Field<SalesInvoice, BigDecimal> EXCHANGE_RATE = DEF.decimal("exchangeRate", "exchange_rate",
      i -> i.exchangeRate, (i, v) -> i.exchangeRate = v).readOnly().scale(10);
  public static final Field<SalesInvoice, String> BILL_TO_NAME = DEF.string("billToName", "bill_to_name",
      i -> i.billToName, (i, v) -> i.billToName = v).readOnly();
  public static final Field<SalesInvoice, String> BILL_TO_ADDRESS_LINE1 = DEF.string("billToAddressLine1", "bill_to_address_line1",
      i -> i.billToAddressLine1, (i, v) -> i.billToAddressLine1 = v).readOnly();
  public static final Field<SalesInvoice, String> BILL_TO_ADDRESS_LINE2 = DEF.string("billToAddressLine2", "bill_to_address_line2",
      i -> i.billToAddressLine2, (i, v) -> i.billToAddressLine2 = v).readOnly();
  public static final Field<SalesInvoice, String> BILL_TO_CITY = DEF.string("billToCity", "bill_to_city",
      i -> i.billToCity, (i, v) -> i.billToCity = v).readOnly();
  public static final Field<SalesInvoice, String> BILL_TO_PROVINCE_CODE = DEF.string("billToProvinceCode", "bill_to_province_code",
      i -> i.billToProvinceCode, (i, v) -> i.billToProvinceCode = v).readOnly();
  public static final Field<SalesInvoice, String> BILL_TO_POSTAL_CODE = DEF.string("billToPostalCode", "bill_to_postal_code",
      i -> i.billToPostalCode, (i, v) -> i.billToPostalCode = v).readOnly();
  public static final Field<SalesInvoice, String> BILL_TO_COUNTRY_CODE = DEF.string("billToCountryCode", "bill_to_country_code",
      i -> i.billToCountryCode, (i, v) -> i.billToCountryCode = v).readOnly();
  public static final Field<SalesInvoice, Instant> POSTED_AT = DEF.instant("postedAt", "posted_at",
      i -> i.postedAt, (i, v) -> i.postedAt = v).readOnly().sortable();
  public static final Field<SalesInvoice, Long> POSTED_BY = DEF.integer("postedBy", "posted_by", i -> i.postedBy,
      (i, v) -> i.postedBy = v).readOnly();
  public static final Field<SalesInvoice, Long> JOURNAL_ENTRY_ID = DEF.integer("journalEntryId",
      "journal_entry_id", i -> i.journalEntryId, (i, v) -> i.journalEntryId = v).readOnly();

  public static final Relation<SalesInvoice, Customer> CUSTOMER_REL = DEF.manyToOne("customer",
      () -> Customer.DEF, "customer_id");
  public static final Relation<SalesInvoice, Currency> CURRENCY_REL = DEF.manyToOne("currency",
      () -> Currency.DEF, "currency_id");
  public static final Relation<SalesInvoice, SalesInvoice> CREDITED_INVOICE_REL = DEF.manyToOne("creditedInvoice",
      () -> SalesInvoice.DEF, "credited_invoice_id");
  public static final Relation<SalesInvoice, SalesInvoiceLine> LINES_REL = DEF.oneToMany("lines",
      () -> SalesInvoiceLine.DEF, "invoice_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4): newest first; amounts in the invoice's currency. */
  static {
    for (Field<SalesInvoice, BigDecimal> f : List.of(SUBTOTAL, GST_AMOUNT, HST_AMOUNT, QST_AMOUNT,
        PST_AMOUNT, TAX_TOTAL, TOTAL, CREDITED_TOTAL)) {
      f.money(CURRENCY_ID).rounded();
    }
    STATUS.defaultValue(InvoiceStatus.DRAFT);
    KIND.defaultValue(InvoiceKind.INVOICE);
    NOTES.multiline();
    CREDITED_INVOICE_ID.quickEntry(false); // only on a credit note
    BILL_TO_ADDRESS_LINE2.quickEntry(false);
    POSTED_BY.references(() -> User.DEF);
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
  private String customerReference;
  private String notes;
  private BigDecimal subtotal;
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
  private Long journalEntryId;
}
