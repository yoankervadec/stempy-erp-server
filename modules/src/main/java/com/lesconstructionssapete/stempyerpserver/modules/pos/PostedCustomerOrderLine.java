package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Location;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A line of a done customer order (docs/ARCHITECTURE.md §33.8, §35.9, §33.15
 * step 9f1), moved with it, keeping its id: fulfilled (its invoice) or
 * cancelled. Every field is read only.
 */
public final class PostedCustomerOrderLine extends StandardEntity {

  public static final EntityDefinition<PostedCustomerOrderLine> DEF = Entities.defineWithoutDelete(
      "postedCustomerOrderLine", "posted_customer_order_lines", PostedCustomerOrderLine::new);

  public static final Field<PostedCustomerOrderLine, Long> ORDER_ID = DEF.integer("orderId", "order_id",
      l -> l.orderId, (l, v) -> l.orderId = v).readOnly();
  public static final Field<PostedCustomerOrderLine, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly();
  public static final Field<PostedCustomerOrderLine, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      l -> l.productId, (l, v) -> l.productId = v).readOnly();
  public static final Field<PostedCustomerOrderLine, String> DESCRIPTION = DEF.string("description", "description",
      l -> l.description, (l, v) -> l.description = v).readOnly();
  public static final Field<PostedCustomerOrderLine, BigDecimal> QUANTITY = DEF.quantity("quantity", "quantity",
      l -> l.quantity, (l, v) -> l.quantity = v).readOnly();
  public static final Field<PostedCustomerOrderLine, Long> UNIT_OF_MEASURE_ID = DEF.integer("unitOfMeasureId",
      "unit_of_measure_id", l -> l.unitOfMeasureId, (l, v) -> l.unitOfMeasureId = v).readOnly();
  public static final Field<PostedCustomerOrderLine, BigDecimal> UNIT_QUANTITY = DEF.quantity("unitQuantity",
      "unit_quantity", l -> l.unitQuantity, (l, v) -> l.unitQuantity = v).readOnly();
  public static final Field<PostedCustomerOrderLine, BigDecimal> STOCK_QUANTITY = DEF.quantity("stockQuantity",
      "stock_quantity", l -> l.stockQuantity, (l, v) -> l.stockQuantity = v).readOnly();
  public static final Field<PostedCustomerOrderLine, BigDecimal> LIST_PRICE = DEF.unitPrice("listPrice",
      "list_price", l -> l.listPrice, (l, v) -> l.listPrice = v).readOnly();
  public static final Field<PostedCustomerOrderLine, BigDecimal> UNIT_PRICE = DEF.unitPrice("unitPrice",
      "unit_price", l -> l.unitPrice, (l, v) -> l.unitPrice = v).readOnly();
  public static final Field<PostedCustomerOrderLine, String> PRICE_OVERRIDE_REASON_CODE = DEF.string(
      "priceOverrideReasonCode", "price_override_reason_code", l -> l.priceOverrideReasonCode,
      (l, v) -> l.priceOverrideReasonCode = v).readOnly().maxLength(20);
  public static final Field<PostedCustomerOrderLine, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", l -> l.discountPercent, (l, v) -> l.discountPercent = v).readOnly().scale(2);
  public static final Field<PostedCustomerOrderLine, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", l -> l.discountAmount, (l, v) -> l.discountAmount = v).readOnly();
  public static final Field<PostedCustomerOrderLine, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", l -> l.discountReasonCode, (l, v) -> l.discountReasonCode = v).readOnly()
      .maxLength(20);
  public static final Field<PostedCustomerOrderLine, BigDecimal> ORDER_DISCOUNT_AMOUNT = DEF.amount(
      "orderDiscountAmount", "order_discount_amount", l -> l.orderDiscountAmount,
      (l, v) -> l.orderDiscountAmount = v).readOnly();
  public static final Field<PostedCustomerOrderLine, String> TAX_CATEGORY_CODE = DEF.string("taxCategoryCode",
      "tax_category_code", l -> l.taxCategoryCode, (l, v) -> l.taxCategoryCode = v).readOnly();
  public static final Field<PostedCustomerOrderLine, BigDecimal> LINE_AMOUNT = DEF.amount("lineAmount",
      "line_amount", l -> l.lineAmount, (l, v) -> l.lineAmount = v).readOnly();
  public static final Field<PostedCustomerOrderLine, BigDecimal> TAX_AMOUNT = DEF.amount("taxAmount", "tax_amount",
      l -> l.taxAmount, (l, v) -> l.taxAmount = v).readOnly();
  public static final Field<PostedCustomerOrderLine, Long> SALES_STAFF_ID = DEF.integer("salesStaffId",
      "sales_staff_id", l -> l.salesStaffId, (l, v) -> l.salesStaffId = v).readOnly();
  /** Where its stock comes from: its sales order's location. */
  public static final Field<PostedCustomerOrderLine, Long> SOURCE_LOCATION_ID = DEF.integer("sourceLocationId",
      "source_location_id", l -> l.sourceLocationId, (l, v) -> l.sourceLocationId = v).readOnly();
  public static final Field<PostedCustomerOrderLine, Long> SALES_ORDER_ID = DEF.integer("salesOrderId",
      "sales_order_id", l -> l.salesOrderId, (l, v) -> l.salesOrderId = v).readOnly();
  public static final Field<PostedCustomerOrderLine, Long> SALES_ORDER_LINE_ID = DEF.integer("salesOrderLineId",
      "sales_order_line_id", l -> l.salesOrderLineId, (l, v) -> l.salesOrderLineId = v).readOnly();
  /** The open pickup cart holding it, then the one that took it (§33.15 step 9e); null: none, or delivered. */
  public static final Field<PostedCustomerOrderLine, Long> PICKUP_TRANSACTION_ID = DEF.integer("pickupTransactionId",
      "pickup_transaction_id", l -> l.pickupTransactionId, (l, v) -> l.pickupTransactionId = v).readOnly();
  /** Its invoice once posted (picked up or delivered), and the day. */
  public static final Field<PostedCustomerOrderLine, Long> INVOICE_ID = DEF.integer("invoiceId", "invoice_id",
      l -> l.invoiceId, (l, v) -> l.invoiceId = v).readOnly();
  public static final Field<PostedCustomerOrderLine, String> INVOICE_NO = DEF.string("invoiceNo", "invoice_no",
      l -> l.invoiceNo, (l, v) -> l.invoiceNo = v).readOnly();
  public static final Field<PostedCustomerOrderLine, java.time.LocalDate> FULFILLED_ON = DEF.date("fulfilledOn",
      "fulfilled_on", l -> l.fulfilledOn, (l, v) -> l.fulfilledOn = v).readOnly();
  /** The open change cart cancelling it, then the one that did (§33.15 step 9f1); the day and why. */
  public static final Field<PostedCustomerOrderLine, Long> CHANGE_TRANSACTION_ID = DEF.integer("changeTransactionId",
      "change_transaction_id", l -> l.changeTransactionId, (l, v) -> l.changeTransactionId = v).readOnly();
  public static final Field<PostedCustomerOrderLine, java.time.LocalDate> CANCELLED_ON = DEF.date("cancelledOn",
      "cancelled_on", l -> l.cancelledOn, (l, v) -> l.cancelledOn = v).readOnly();
  public static final Field<PostedCustomerOrderLine, String> CANCEL_REASON_CODE = DEF.string("cancelReasonCode",
      "cancel_reason_code", l -> l.cancelReasonCode, (l, v) -> l.cancelReasonCode = v).readOnly().maxLength(20);

  /** The change cart that added it, and the line that replaced it (§33.15 step 9f2). */
  public static final Field<PostedCustomerOrderLine, Long> ADDED_TRANSACTION_ID = DEF.integer("addedTransactionId",
      "added_transaction_id", l -> l.addedTransactionId, (l, v) -> l.addedTransactionId = v).readOnly();
  public static final Field<PostedCustomerOrderLine, Long> REPLACED_BY_LINE_ID = DEF.integer("replacedByLineId",
      "replaced_by_line_id", l -> l.replacedByLineId, (l, v) -> l.replacedByLineId = v).readOnly();

  public static final Relation<PostedCustomerOrderLine, PostedCustomerOrder> ORDER_REL = DEF.manyToOne("order",
      () -> PostedCustomerOrder.DEF, "order_id");
  public static final Relation<PostedCustomerOrderLine, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<PostedCustomerOrderLine, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");
  public static final Relation<PostedCustomerOrderLine, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<PostedCustomerOrderLine, Location> SOURCE_LOCATION_REL = DEF.manyToOne(
      "sourceLocation", () -> Location.DEF, "source_location_id");

  static {
    for (Field<PostedCustomerOrderLine, BigDecimal> f : List.of(LIST_PRICE, UNIT_PRICE)) {
      f.money(ORDER_REL, PostedCustomerOrder.CURRENCY_ID);
    }
    for (Field<PostedCustomerOrderLine, BigDecimal> f : List.of(DISCOUNT_AMOUNT, ORDER_DISCOUNT_AMOUNT, LINE_AMOUNT,
        TAX_AMOUNT)) {
      f.money(ORDER_REL, PostedCustomerOrder.CURRENCY_ID).rounded();
    }
    DEF.listColumns(LINE_NO, PRODUCT_ID, DESCRIPTION, QUANTITY, UNIT_PRICE, LINE_AMOUNT, SOURCE_LOCATION_ID,
        INVOICE_NO, FULFILLED_ON, CANCELLED_ON)
        .defaultSort(SortKey.asc(LINE_NO));
  }

  private Long orderId;
  private Long lineNo;
  private Long productId;
  private String description;
  private BigDecimal quantity;
  private Long unitOfMeasureId;
  private BigDecimal unitQuantity;
  private BigDecimal stockQuantity;
  private BigDecimal listPrice;
  private BigDecimal unitPrice;
  private String priceOverrideReasonCode;
  private BigDecimal discountPercent;
  private BigDecimal discountAmount;
  private String discountReasonCode;
  private BigDecimal orderDiscountAmount;
  private String taxCategoryCode;
  private BigDecimal lineAmount;
  private BigDecimal taxAmount;
  private Long salesStaffId;
  private Long sourceLocationId;
  private Long salesOrderId;
  private Long salesOrderLineId;
  private Long pickupTransactionId;
  private Long invoiceId;
  private String invoiceNo;
  private java.time.LocalDate fulfilledOn;
  private Long changeTransactionId;
  private java.time.LocalDate cancelledOn;
  private String cancelReasonCode;
  private Long addedTransactionId;
  private Long replacedByLineId;
}
