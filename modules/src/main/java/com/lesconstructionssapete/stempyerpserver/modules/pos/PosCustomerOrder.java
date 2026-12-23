package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.Currency;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A customer order taken at the register (docs/ARCHITECTURE.md §33.8, §33.15
 * step 9d1): what the customer sees, numbered per store
 * ({STORE:4}{SEQ:6}). Made when its cart completes, with one sales order per
 * source location doing the work (reserved there, posted when its lines
 * leave). Its amounts are its cart's; its sales orders' taxes, rounded per
 * order, may differ from them by a cent. Written by the till only, read in
 * the back office (/pos/customer-orders).
 */
public final class PosCustomerOrder extends StandardEntity {

  public static final EntityDefinition<PosCustomerOrder> DEF = Entities.define("posCustomerOrder",
      "pos_customer_orders", PosCustomerOrder::new);

  public static final Field<PosCustomerOrder, String> ORDER_NO = DEF.string("orderNo", "order_no",
      o -> o.orderNo, (o, v) -> o.orderNo = v).readOnly().unique().maxLength(50);
  public static final Field<PosCustomerOrder, CustomerOrderStatus> STATUS = DEF.enumeration("status", "status",
      CustomerOrderStatus.class, o -> o.status, (o, v) -> o.status = v).readOnly();
  public static final Field<PosCustomerOrder, Long> CUSTOMER_ID = DEF.integer("customerId", "customer_id",
      o -> o.customerId, (o, v) -> o.customerId = v).readOnly();
  /** Where it was taken: its pickup store. */
  public static final Field<PosCustomerOrder, Long> STORE_ID = DEF.integer("storeId", "store_id",
      o -> o.storeId, (o, v) -> o.storeId = v).readOnly();
  /** The cart that took it. */
  public static final Field<PosCustomerOrder, Long> TRANSACTION_ID = DEF.integer("transactionId",
      "transaction_id", o -> o.transactionId, (o, v) -> o.transactionId = v).readOnly();
  public static final Field<PosCustomerOrder, Long> TAKEN_BY_EMPLOYEE_ID = DEF.integer("takenByEmployeeId",
      "taken_by_employee_id", o -> o.takenByEmployeeId, (o, v) -> o.takenByEmployeeId = v).readOnly();
  public static final Field<PosCustomerOrder, Long> SALES_STAFF_ID = DEF.integer("salesStaffId", "sales_staff_id",
      o -> o.salesStaffId, (o, v) -> o.salesStaffId = v).readOnly();
  /** Its session's business date. */
  public static final Field<PosCustomerOrder, LocalDate> ORDER_DATE = DEF.date("orderDate", "order_date",
      o -> o.orderDate, (o, v) -> o.orderDate = v).readOnly();
  public static final Field<PosCustomerOrder, Fulfillment> FULFILLMENT = DEF.enumeration("fulfillment",
      "fulfillment", Fulfillment.class, o -> o.fulfillment, (o, v) -> o.fulfillment = v).readOnly();
  public static final Field<PosCustomerOrder, LocalDate> REQUESTED_DATE = DEF.date("requestedDate",
      "requested_date", o -> o.requestedDate, (o, v) -> o.requestedDate = v).readOnly();
  public static final Field<PosCustomerOrder, String> DELIVERY_ADDRESS_LINE1 = DEF.string("deliveryAddressLine1",
      "delivery_address_line1", o -> o.deliveryAddressLine1, (o, v) -> o.deliveryAddressLine1 = v).readOnly()
      .maxLength(255);
  public static final Field<PosCustomerOrder, String> DELIVERY_ADDRESS_LINE2 = DEF.string("deliveryAddressLine2",
      "delivery_address_line2", o -> o.deliveryAddressLine2, (o, v) -> o.deliveryAddressLine2 = v).readOnly()
      .maxLength(255);
  public static final Field<PosCustomerOrder, String> DELIVERY_CITY = DEF.string("deliveryCity", "delivery_city",
      o -> o.deliveryCity, (o, v) -> o.deliveryCity = v).readOnly().maxLength(100);
  public static final Field<PosCustomerOrder, String> DELIVERY_PROVINCE_CODE = DEF.string("deliveryProvinceCode",
      "delivery_province_code", o -> o.deliveryProvinceCode, (o, v) -> o.deliveryProvinceCode = v).readOnly()
      .maxLength(10);
  public static final Field<PosCustomerOrder, String> DELIVERY_POSTAL_CODE = DEF.string("deliveryPostalCode",
      "delivery_postal_code", o -> o.deliveryPostalCode, (o, v) -> o.deliveryPostalCode = v).readOnly()
      .maxLength(20);
  public static final Field<PosCustomerOrder, String> DELIVERY_COUNTRY_CODE = DEF.string("deliveryCountryCode",
      "delivery_country_code", o -> o.deliveryCountryCode, (o, v) -> o.deliveryCountryCode = v).readOnly()
      .maxLength(2);
  public static final Field<PosCustomerOrder, Long> CURRENCY_ID = DEF.integer("currencyId", "currency_id",
      o -> o.currencyId, (o, v) -> o.currencyId = v).readOnly();
  public static final Field<PosCustomerOrder, String> PLACE_OF_SUPPLY = DEF.string("placeOfSupply",
      "place_of_supply", o -> o.placeOfSupply, (o, v) -> o.placeOfSupply = v).readOnly().maxLength(10);
  public static final Field<PosCustomerOrder, String> TAX_EXEMPTION_CODE = DEF.string("taxExemptionCode",
      "tax_exemption_code", o -> o.taxExemptionCode, (o, v) -> o.taxExemptionCode = v).readOnly().maxLength(20);
  public static final Field<PosCustomerOrder, String> TAX_EXEMPTION_NUMBER = DEF.string("taxExemptionNumber",
      "tax_exemption_number", o -> o.taxExemptionNumber, (o, v) -> o.taxExemptionNumber = v).readOnly()
      .maxLength(50);
  public static final Field<PosCustomerOrder, String> TAX_EXEMPTION_HOLDER = DEF.string("taxExemptionHolder",
      "tax_exemption_holder", o -> o.taxExemptionHolder, (o, v) -> o.taxExemptionHolder = v).readOnly()
      .maxLength(255);
  public static final Field<PosCustomerOrder, String> NOTE = DEF.string("note", "note", o -> o.note,
      (o, v) -> o.note = v).readOnly().maxLength(255);
  public static final Field<PosCustomerOrder, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", o -> o.discountPercent, (o, v) -> o.discountPercent = v).readOnly().scale(2);
  public static final Field<PosCustomerOrder, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", o -> o.discountAmount, (o, v) -> o.discountAmount = v).readOnly();
  public static final Field<PosCustomerOrder, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", o -> o.discountReasonCode, (o, v) -> o.discountReasonCode = v).readOnly()
      .maxLength(20);
  public static final Field<PosCustomerOrder, BigDecimal> SUBTOTAL = DEF.amount("subtotal", "subtotal",
      o -> o.subtotal, (o, v) -> o.subtotal = v).readOnly();
  public static final Field<PosCustomerOrder, BigDecimal> LINE_DISCOUNT_TOTAL = DEF.amount("lineDiscountTotal",
      "line_discount_total", o -> o.lineDiscountTotal, (o, v) -> o.lineDiscountTotal = v).readOnly();
  public static final Field<PosCustomerOrder, BigDecimal> ORDER_DISCOUNT_TOTAL = DEF.amount("orderDiscountTotal",
      "order_discount_total", o -> o.orderDiscountTotal, (o, v) -> o.orderDiscountTotal = v).readOnly();
  public static final Field<PosCustomerOrder, BigDecimal> GST_AMOUNT = DEF.amount("gstAmount", "gst_amount",
      o -> o.gstAmount, (o, v) -> o.gstAmount = v).readOnly();
  public static final Field<PosCustomerOrder, BigDecimal> HST_AMOUNT = DEF.amount("hstAmount", "hst_amount",
      o -> o.hstAmount, (o, v) -> o.hstAmount = v).readOnly();
  public static final Field<PosCustomerOrder, BigDecimal> QST_AMOUNT = DEF.amount("qstAmount", "qst_amount",
      o -> o.qstAmount, (o, v) -> o.qstAmount = v).readOnly();
  public static final Field<PosCustomerOrder, BigDecimal> PST_AMOUNT = DEF.amount("pstAmount", "pst_amount",
      o -> o.pstAmount, (o, v) -> o.pstAmount = v).readOnly();
  public static final Field<PosCustomerOrder, BigDecimal> TAX_TOTAL = DEF.amount("taxTotal", "tax_total",
      o -> o.taxTotal, (o, v) -> o.taxTotal = v).readOnly();
  public static final Field<PosCustomerOrder, BigDecimal> TOTAL = DEF.amount("total", "total", o -> o.total,
      (o, v) -> o.total = v).readOnly();

  /** What its deposits came to (§33.15 step 9d2), kept as each is taken. */
  public static final Field<PosCustomerOrder, BigDecimal> DEPOSIT_TOTAL = DEF.amount("depositTotal",
      "deposit_total", o -> o.depositTotal, (o, v) -> o.depositTotal = v).readOnly();
  /** What its deposits paid of its invoices so far (§33.15 step 9e); the rest of depositTotal is still held. */
  public static final Field<PosCustomerOrder, BigDecimal> DEPOSIT_APPLIED = DEF.amount("depositApplied",
      "deposit_applied", o -> o.depositApplied, (o, v) -> o.depositApplied = v).readOnly();
  /** What its cancelled lines came to, taxes in (§33.15 step 9f1). */
  public static final Field<PosCustomerOrder, BigDecimal> CANCELLED_TOTAL = DEF.amount("cancelledTotal",
      "cancelled_total", o -> o.cancelledTotal, (o, v) -> o.cancelledTotal = v).readOnly();
  /** What left its deposits (§33.15 step 9f1): refunded in tenders, or transferred to another order. */
  public static final Field<PosCustomerOrder, BigDecimal> DEPOSIT_REFUNDED = DEF.amount("depositRefunded",
      "deposit_refunded", o -> o.depositRefunded, (o, v) -> o.depositRefunded = v).readOnly();

  public static final Relation<PosCustomerOrder, Customer> CUSTOMER_REL = DEF.manyToOne("customer",
      () -> Customer.DEF, "customer_id");
  public static final Relation<PosCustomerOrder, PosStore> STORE_REL = DEF.manyToOne("store", () -> PosStore.DEF,
      "store_id");
  public static final Relation<PosCustomerOrder, PosTransaction> TRANSACTION_REL = DEF.manyToOne("transaction",
      () -> PosTransaction.DEF, "transaction_id");
  public static final Relation<PosCustomerOrder, Employee> TAKEN_BY_REL = DEF.manyToOne("takenByEmployee",
      () -> Employee.DEF, "taken_by_employee_id");
  public static final Relation<PosCustomerOrder, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<PosCustomerOrder, Currency> CURRENCY_REL = DEF.manyToOne("currency",
      () -> Currency.DEF, "currency_id");
  public static final Relation<PosCustomerOrder, PosCustomerOrderLine> LINES_REL = DEF.oneToMany("lines",
      () -> PosCustomerOrderLine.DEF, "order_id");

  static {
    for (Field<PosCustomerOrder, BigDecimal> f : List.of(DISCOUNT_AMOUNT, SUBTOTAL, LINE_DISCOUNT_TOTAL,
        ORDER_DISCOUNT_TOTAL, GST_AMOUNT, HST_AMOUNT, QST_AMOUNT, PST_AMOUNT, TAX_TOTAL, TOTAL, DEPOSIT_TOTAL,
        DEPOSIT_APPLIED, CANCELLED_TOTAL, DEPOSIT_REFUNDED)) {
      f.money(CURRENCY_ID).rounded();
    }
    DEPOSIT_TOTAL.defaultValue(BigDecimal.ZERO);
    DEPOSIT_APPLIED.defaultValue(BigDecimal.ZERO);
    CANCELLED_TOTAL.defaultValue(BigDecimal.ZERO);
    DEPOSIT_REFUNDED.defaultValue(BigDecimal.ZERO);
    DEF.titleField(ORDER_NO)
        .listColumns(ORDER_NO, STATUS, CUSTOMER_ID, STORE_ID, ORDER_DATE, FULFILLMENT, TOTAL)
        .defaultSort(SortKey.desc(DEF.id()));
  }

  private String orderNo;
  private CustomerOrderStatus status;
  private Long customerId;
  private Long storeId;
  private Long transactionId;
  private Long takenByEmployeeId;
  private Long salesStaffId;
  private LocalDate orderDate;
  private Fulfillment fulfillment;
  private LocalDate requestedDate;
  private String deliveryAddressLine1;
  private String deliveryAddressLine2;
  private String deliveryCity;
  private String deliveryProvinceCode;
  private String deliveryPostalCode;
  private String deliveryCountryCode;
  private Long currencyId;
  private String placeOfSupply;
  private String taxExemptionCode;
  private String taxExemptionNumber;
  private String taxExemptionHolder;
  private String note;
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
  private BigDecimal depositTotal;
  private BigDecimal depositApplied;
  private BigDecimal cancelledTotal;
  private BigDecimal depositRefunded;
}
