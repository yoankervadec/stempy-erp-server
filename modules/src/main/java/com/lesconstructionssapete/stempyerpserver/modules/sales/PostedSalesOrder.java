package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Location;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.Currency;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;

/**
 * A done sales order (docs/ARCHITECTURE.md §33.8, §35.9): moved here, keeping
 * its id and its lines', when its last line posted (POSTED) or when it was
 * closed with lines left (CLOSED). Every field is read only.
 */
public final class PostedSalesOrder extends StandardEntity {

  public static final EntityDefinition<PostedSalesOrder> DEF = Entities.defineWithoutDelete(
      "postedSalesOrder", "posted_sales_orders", PostedSalesOrder::new);

  public static final Field<PostedSalesOrder, String> ORDER_NO = DEF.string("orderNo", "order_no", i -> i.orderNo,
      (i, v) -> i.orderNo = v).readOnly().unique().maxLength(50);

  public static final Field<PostedSalesOrder, SalesOrderStatus> STATUS = DEF.enumeration("status", "status",
      SalesOrderStatus.class, i -> i.status, (i, v) -> i.status = v).readOnly();
  public static final Field<PostedSalesOrder, Long> CUSTOMER_ID = DEF.integer("customerId", "customer_id",
      i -> i.customerId, (i, v) -> i.customerId = v).required().readOnly();
  public static final Field<PostedSalesOrder, Long> CURRENCY_ID = DEF.integer("currencyId", "currency_id",
      i -> i.currencyId, (i, v) -> i.currencyId = v).required().readOnly();
  /** The order's date: its prices and taxes are this day's; a new order is dated the work date. */
  public static final Field<PostedSalesOrder, LocalDate> ORDER_DATE = DEF.date("orderDate", "order_date",
      i -> i.orderDate, (i, v) -> i.orderDate = v).required().readOnly();
  /** When the customer wants the goods: informative. */
  public static final Field<PostedSalesOrder, LocalDate> REQUESTED_DATE = DEF.date("requestedDate", "requested_date",
      i -> i.requestedDate, (i, v) -> i.requestedDate = v).readOnly();
  /** Where the supply is made, as the tax rules name it: "CA-QC". */
  public static final Field<PostedSalesOrder, String> PLACE_OF_SUPPLY = DEF.string("placeOfSupply", "place_of_supply",
      i -> i.placeOfSupply, (i, v) -> i.placeOfSupply = v).pattern("CA-[A-Z]{2}").maxLength(10).readOnly();
  /** The order's tax exemption (§19.7), as an invoice's: a new order takes its customer's. */
  public static final Field<PostedSalesOrder, String> TAX_EXEMPTION_CODE = DEF.string("taxExemptionCode",
      "tax_exemption_code", i -> i.taxExemptionCode, (i, v) -> i.taxExemptionCode = v).maxLength(20).readOnly();
  /** The exemption certificate's number: required to post when its type says so. */
  public static final Field<PostedSalesOrder, String> TAX_EXEMPTION_NUMBER = DEF.string("taxExemptionNumber",
      "tax_exemption_number", i -> i.taxExemptionNumber, (i, v) -> i.taxExemptionNumber = v).maxLength(50).readOnly();
  /** Whose certificate it is, when not the customer's (a walk-in at the till); null: the customer. */
  public static final Field<PostedSalesOrder, String> TAX_EXEMPTION_HOLDER = DEF.string("taxExemptionHolder",
      "tax_exemption_holder", i -> i.taxExemptionHolder, (i, v) -> i.taxExemptionHolder = v).maxLength(255).readOnly();
  /**
   * The source location (§33.8): every inventory line reserves and leaves
   * there. A new order takes the sales setup's default location.
   */
  public static final Field<PostedSalesOrder, Long> LOCATION_ID = DEF.integer("locationId", "location_id",
      i -> i.locationId, (i, v) -> i.locationId = v).required().readOnly();
  public static final Field<PostedSalesOrder, String> CUSTOMER_REFERENCE = DEF.string("customerReference",
      "customer_reference", i -> i.customerReference, (i, v) -> i.customerReference = v).maxLength(50).readOnly();
  /** Who the sale is allocated to (§33.11): each line's, when the line names no one. */
  public static final Field<PostedSalesOrder, Long> SALES_STAFF_ID = DEF.integer("salesStaffId", "sales_staff_id",
      i -> i.salesStaffId, (i, v) -> i.salesStaffId = v).readOnly();
  public static final Field<PostedSalesOrder, String> NOTES = DEF.string("notes", "notes", i -> i.notes,
      (i, v) -> i.notes = v).maxLength(2000).readOnly();
  /** The customer order that made it (§33.15 step 9d1); null for a back-office order. */
  public static final Field<PostedSalesOrder, Long> CUSTOMER_ORDER_ID = DEF.integer("customerOrderId",
      "customer_order_id", i -> i.customerOrderId, (i, v) -> i.customerOrderId = v).readOnly();
  public static final Field<PostedSalesOrder, String> CUSTOMER_ORDER_NO = DEF.string("customerOrderNo",
      "customer_order_no", i -> i.customerOrderNo, (i, v) -> i.customerOrderNo = v).readOnly().maxLength(50);

  /** The order's discount, a percentage of the lines' amounts or an amount: one or the other (§32.5). */
  public static final Field<PostedSalesOrder, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", i -> i.discountPercent, (i, v) -> i.discountPercent = v).scale(2).min("0").max("100").readOnly();
  public static final Field<PostedSalesOrder, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", i -> i.discountAmount, (i, v) -> i.discountAmount = v).min("0").readOnly();
  public static final Field<PostedSalesOrder, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", i -> i.discountReasonCode, (i, v) -> i.discountReasonCode = v).maxLength(20).readOnly();

  /** The lines' amounts, after every discount. */
  public static final Field<PostedSalesOrder, BigDecimal> SUBTOTAL = DEF.amount("subtotal", "subtotal", i -> i.subtotal,
      (i, v) -> i.subtotal = v).readOnly();
  /** What the lines' own discounts took off. */
  public static final Field<PostedSalesOrder, BigDecimal> LINE_DISCOUNT_TOTAL = DEF.amount("lineDiscountTotal",
      "line_discount_total", i -> i.lineDiscountTotal, (i, v) -> i.lineDiscountTotal = v).readOnly();
  /** What the order's discount took off, spread over the lines. */
  public static final Field<PostedSalesOrder, BigDecimal> ORDER_DISCOUNT_TOTAL = DEF.amount("orderDiscountTotal",
      "order_discount_total", i -> i.orderDiscountTotal, (i, v) -> i.orderDiscountTotal = v).readOnly();
  public static final Field<PostedSalesOrder, BigDecimal> GST_AMOUNT = DEF.amount("gstAmount", "gst_amount", i -> i.gstAmount,
      (i, v) -> i.gstAmount = v).readOnly();
  public static final Field<PostedSalesOrder, BigDecimal> HST_AMOUNT = DEF.amount("hstAmount", "hst_amount", i -> i.hstAmount,
      (i, v) -> i.hstAmount = v).readOnly();
  public static final Field<PostedSalesOrder, BigDecimal> QST_AMOUNT = DEF.amount("qstAmount", "qst_amount", i -> i.qstAmount,
      (i, v) -> i.qstAmount = v).readOnly();
  public static final Field<PostedSalesOrder, BigDecimal> PST_AMOUNT = DEF.amount("pstAmount", "pst_amount", i -> i.pstAmount,
      (i, v) -> i.pstAmount = v).readOnly();
  public static final Field<PostedSalesOrder, BigDecimal> TAX_TOTAL = DEF.amount("taxTotal", "tax_total", i -> i.taxTotal,
      (i, v) -> i.taxTotal = v).readOnly();
  public static final Field<PostedSalesOrder, BigDecimal> TOTAL = DEF.amount("total", "total", i -> i.total,
      (i, v) -> i.total = v).readOnly();


  /** When it was done: its last line posted, or closed; and by whom. */
  public static final Field<PostedSalesOrder, Instant> COMPLETED_AT = DEF.instant("completedAt", "completed_at",
      i -> i.completedAt, (i, v) -> i.completedAt = v).readOnly();
  public static final Field<PostedSalesOrder, Long> COMPLETED_BY = DEF.integer("completedBy", "completed_by",
      i -> i.completedBy, (i, v) -> i.completedBy = v).readOnly();
  /** Why it was closed with lines left; null when every line posted. */
  public static final Field<PostedSalesOrder, String> CLOSE_REASON = DEF.string("closeReason", "close_reason",
      i -> i.closeReason, (i, v) -> i.closeReason = v).maxLength(255).readOnly();

  public static final Relation<PostedSalesOrder, Customer> CUSTOMER_REL = DEF.manyToOne("customer",
      () -> Customer.DEF, "customer_id");
  public static final Relation<PostedSalesOrder, Currency> CURRENCY_REL = DEF.manyToOne("currency",
      () -> Currency.DEF, "currency_id");
  public static final Relation<PostedSalesOrder, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<PostedSalesOrder, Location> LOCATION_REL = DEF.manyToOne("location",
      () -> Location.DEF, "location_id");
  public static final Relation<PostedSalesOrder, PostedSalesOrderLine> LINES_REL = DEF.oneToMany("lines",
      () -> PostedSalesOrderLine.DEF, "order_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4): newest first; amounts in the order's currency. */
  static {
    for (Field<PostedSalesOrder, BigDecimal> f : List.of(SUBTOTAL, GST_AMOUNT, HST_AMOUNT, QST_AMOUNT,
        PST_AMOUNT, TAX_TOTAL, TOTAL, DISCOUNT_AMOUNT, LINE_DISCOUNT_TOTAL, ORDER_DISCOUNT_TOTAL)) {
      f.money(CURRENCY_ID).rounded();
    }
    NOTES.multiline();
    COMPLETED_BY.references(() -> User.DEF);
    DEF.subtitleField(CUSTOMER_REFERENCE)
        .listColumns(ORDER_NO, STATUS, CUSTOMER_ID, ORDER_DATE, LOCATION_ID, TOTAL, COMPLETED_AT)
        .defaultSort(SortKey.desc(ORDER_DATE));
  }

  private String orderNo;
  private SalesOrderStatus status;
  private Long customerId;
  private Long currencyId;
  private LocalDate orderDate;
  private LocalDate requestedDate;
  private String placeOfSupply;
  private String taxExemptionCode;
  private String taxExemptionNumber;
  private String taxExemptionHolder;
  private Long locationId;
  private String customerReference;
  private Long salesStaffId;
  private String notes;
  private Long customerOrderId;
  private String customerOrderNo;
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
  private Instant completedAt;
  private Long completedBy;
  private String closeReason;
}
