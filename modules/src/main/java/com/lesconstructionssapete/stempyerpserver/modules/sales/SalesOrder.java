package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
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

/**
 * A sales order made in the back office (docs/ARCHITECTURE.md §33.8): a
 * customer, one source location, lines priced as an invoice's (§32.5), every
 * inventory line reserved at the location when saved (§30.5). Its fields are
 * named as an invoice's, so SalesOrderService prices it with the invoice's
 * rules; every amount is money in the order's currency, rounded to it.
 * Numbered SO-{SEQ:6} when created.
 */
public final class SalesOrder extends StandardEntity {

  public static final EntityDefinition<SalesOrder> DEF = Entities.define("salesOrder", "sales_orders",
      SalesOrder::new);

  /** Taken from the series when the order is first saved. */
  public static final Field<SalesOrder, String> ORDER_NO = DEF.string("orderNo", "order_no", i -> i.orderNo,
      (i, v) -> i.orderNo = v).readOnly().unique().maxLength(50);

  public static final Field<SalesOrder, SalesOrderStatus> STATUS = DEF.enumeration("status", "status",
      SalesOrderStatus.class, i -> i.status, (i, v) -> i.status = v).readOnly();
  public static final Field<SalesOrder, Long> CUSTOMER_ID = DEF.integer("customerId", "customer_id",
      i -> i.customerId, (i, v) -> i.customerId = v).required();
  public static final Field<SalesOrder, Long> CURRENCY_ID = DEF.integer("currencyId", "currency_id",
      i -> i.currencyId, (i, v) -> i.currencyId = v).required();
  /** The order's date: its prices and taxes are this day's; a new order is dated the work date. */
  public static final Field<SalesOrder, LocalDate> ORDER_DATE = DEF.date("orderDate", "order_date",
      i -> i.orderDate, (i, v) -> i.orderDate = v).required();
  /** When the customer wants the goods: informative. */
  public static final Field<SalesOrder, LocalDate> REQUESTED_DATE = DEF.date("requestedDate", "requested_date",
      i -> i.requestedDate, (i, v) -> i.requestedDate = v);
  /** Where the supply is made, as the tax rules name it: "CA-QC". */
  public static final Field<SalesOrder, String> PLACE_OF_SUPPLY = DEF.string("placeOfSupply", "place_of_supply",
      i -> i.placeOfSupply, (i, v) -> i.placeOfSupply = v).pattern("CA-[A-Z]{2}").maxLength(10);
  /** The order's tax exemption (§19.7), as an invoice's: a new order takes its customer's. */
  public static final Field<SalesOrder, String> TAX_EXEMPTION_CODE = DEF.string("taxExemptionCode",
      "tax_exemption_code", i -> i.taxExemptionCode, (i, v) -> i.taxExemptionCode = v).maxLength(20);
  /** The exemption certificate's number: required to post when its type says so. */
  public static final Field<SalesOrder, String> TAX_EXEMPTION_NUMBER = DEF.string("taxExemptionNumber",
      "tax_exemption_number", i -> i.taxExemptionNumber, (i, v) -> i.taxExemptionNumber = v).maxLength(50);
  /** Whose certificate it is, when not the customer's (a walk-in at the till); null: the customer. */
  public static final Field<SalesOrder, String> TAX_EXEMPTION_HOLDER = DEF.string("taxExemptionHolder",
      "tax_exemption_holder", i -> i.taxExemptionHolder, (i, v) -> i.taxExemptionHolder = v).maxLength(255);
  /**
   * The source location (§33.8): every inventory line reserves and leaves
   * there. A new order takes the sales setup's default location.
   */
  public static final Field<SalesOrder, Long> LOCATION_ID = DEF.integer("locationId", "location_id",
      i -> i.locationId, (i, v) -> i.locationId = v).required();
  public static final Field<SalesOrder, String> CUSTOMER_REFERENCE = DEF.string("customerReference",
      "customer_reference", i -> i.customerReference, (i, v) -> i.customerReference = v).maxLength(50);
  /** Who the sale is allocated to (§33.11): each line's, when the line names no one. */
  public static final Field<SalesOrder, Long> SALES_STAFF_ID = DEF.integer("salesStaffId", "sales_staff_id",
      i -> i.salesStaffId, (i, v) -> i.salesStaffId = v);
  public static final Field<SalesOrder, String> NOTES = DEF.string("notes", "notes", i -> i.notes,
      (i, v) -> i.notes = v).maxLength(2000);
  /**
   * The customer order that made it (§33.8, §33.15 step 9d1); null for a
   * back-office order. Such an order is read and posted in the back office,
   * changed, deleted and closed only through its customer order.
   */
  public static final Field<SalesOrder, Long> CUSTOMER_ORDER_ID = DEF.integer("customerOrderId",
      "customer_order_id", i -> i.customerOrderId, (i, v) -> i.customerOrderId = v).readOnly();
  public static final Field<SalesOrder, String> CUSTOMER_ORDER_NO = DEF.string("customerOrderNo",
      "customer_order_no", i -> i.customerOrderNo, (i, v) -> i.customerOrderNo = v).readOnly().maxLength(50);

  /** The order's discount, a percentage of the lines' amounts or an amount: one or the other (§32.5). */
  public static final Field<SalesOrder, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", i -> i.discountPercent, (i, v) -> i.discountPercent = v).scale(2).min("0").max("100");
  public static final Field<SalesOrder, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", i -> i.discountAmount, (i, v) -> i.discountAmount = v).min("0");
  public static final Field<SalesOrder, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", i -> i.discountReasonCode, (i, v) -> i.discountReasonCode = v).maxLength(20);

  /** The lines' amounts, after every discount. */
  public static final Field<SalesOrder, BigDecimal> SUBTOTAL = DEF.amount("subtotal", "subtotal", i -> i.subtotal,
      (i, v) -> i.subtotal = v).readOnly();
  /** What the lines' own discounts took off. */
  public static final Field<SalesOrder, BigDecimal> LINE_DISCOUNT_TOTAL = DEF.amount("lineDiscountTotal",
      "line_discount_total", i -> i.lineDiscountTotal, (i, v) -> i.lineDiscountTotal = v).readOnly();
  /** What the order's discount took off, spread over the lines. */
  public static final Field<SalesOrder, BigDecimal> ORDER_DISCOUNT_TOTAL = DEF.amount("orderDiscountTotal",
      "order_discount_total", i -> i.orderDiscountTotal, (i, v) -> i.orderDiscountTotal = v).readOnly();
  public static final Field<SalesOrder, BigDecimal> GST_AMOUNT = DEF.amount("gstAmount", "gst_amount", i -> i.gstAmount,
      (i, v) -> i.gstAmount = v).readOnly();
  public static final Field<SalesOrder, BigDecimal> HST_AMOUNT = DEF.amount("hstAmount", "hst_amount", i -> i.hstAmount,
      (i, v) -> i.hstAmount = v).readOnly();
  public static final Field<SalesOrder, BigDecimal> QST_AMOUNT = DEF.amount("qstAmount", "qst_amount", i -> i.qstAmount,
      (i, v) -> i.qstAmount = v).readOnly();
  public static final Field<SalesOrder, BigDecimal> PST_AMOUNT = DEF.amount("pstAmount", "pst_amount", i -> i.pstAmount,
      (i, v) -> i.pstAmount = v).readOnly();
  public static final Field<SalesOrder, BigDecimal> TAX_TOTAL = DEF.amount("taxTotal", "tax_total", i -> i.taxTotal,
      (i, v) -> i.taxTotal = v).readOnly();
  public static final Field<SalesOrder, BigDecimal> TOTAL = DEF.amount("total", "total", i -> i.total,
      (i, v) -> i.total = v).readOnly();


  public static final Relation<SalesOrder, Customer> CUSTOMER_REL = DEF.manyToOne("customer",
      () -> Customer.DEF, "customer_id");
  public static final Relation<SalesOrder, Currency> CURRENCY_REL = DEF.manyToOne("currency",
      () -> Currency.DEF, "currency_id");
  public static final Relation<SalesOrder, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<SalesOrder, Location> LOCATION_REL = DEF.manyToOne("location",
      () -> Location.DEF, "location_id");
  public static final Relation<SalesOrder, SalesOrderLine> LINES_REL = DEF.oneToMany("lines",
      () -> SalesOrderLine.DEF, "order_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4): newest first; amounts in the order's currency. */
  static {
    for (Field<SalesOrder, BigDecimal> f : List.of(SUBTOTAL, GST_AMOUNT, HST_AMOUNT, QST_AMOUNT,
        PST_AMOUNT, TAX_TOTAL, TOTAL, DISCOUNT_AMOUNT, LINE_DISCOUNT_TOTAL, ORDER_DISCOUNT_TOTAL)) {
      f.money(CURRENCY_ID).rounded();
    }
    // Computed on every save; zero until the first lines.
    for (Field<SalesOrder, BigDecimal> f : List.of(SUBTOTAL, LINE_DISCOUNT_TOTAL, ORDER_DISCOUNT_TOTAL, GST_AMOUNT,
        HST_AMOUNT, QST_AMOUNT, PST_AMOUNT, TAX_TOTAL, TOTAL)) {
      f.defaultValue(BigDecimal.ZERO);
    }
    for (Field<SalesOrder, ?> f : List.of(DISCOUNT_PERCENT, DISCOUNT_AMOUNT, DISCOUNT_REASON_CODE)) {
      f.quickEntry(false);
    }
    STATUS.defaultValue(SalesOrderStatus.OPEN);
    NOTES.multiline();
    for (Field<SalesOrder, ?> f : List.of(TAX_EXEMPTION_CODE, TAX_EXEMPTION_NUMBER, TAX_EXEMPTION_HOLDER)) {
      f.quickEntry(false);
    }
    DEF.subtitleField(CUSTOMER_REFERENCE)
        .listColumns(ORDER_NO, CUSTOMER_ID, ORDER_DATE, LOCATION_ID, TOTAL)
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
}
