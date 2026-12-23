package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;

/**
 * A done sales order's line (docs/ARCHITECTURE.md §33.8, §35.9), moved with
 * its order, keeping its id: what it posted to, or nothing when the order was
 * closed before it posted. Every field is read only.
 */
public final class PostedSalesOrderLine extends StandardEntity {

  public static final EntityDefinition<PostedSalesOrderLine> DEF = Entities.defineWithoutDelete(
      "postedSalesOrderLine", "posted_sales_order_lines", PostedSalesOrderLine::new);

  public static final Field<PostedSalesOrderLine, Long> ORDER_ID = DEF.integer("orderId", "order_id",
      l -> l.orderId, (l, v) -> l.orderId = v).required().immutable().readOnly();
  public static final Field<PostedSalesOrderLine, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly();
  public static final Field<PostedSalesOrderLine, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      l -> l.productId, (l, v) -> l.productId = v).readOnly();
  public static final Field<PostedSalesOrderLine, String> DESCRIPTION = DEF.string("description", "description",
      l -> l.description, (l, v) -> l.description = v).required().maxLength(255).readOnly();
  public static final Field<PostedSalesOrderLine, BigDecimal> QUANTITY = DEF.quantity("quantity", "quantity",
      l -> l.quantity, (l, v) -> l.quantity = v).required().scale(4).readOnly();
  /** A sellable unit of the product (§33.17); left out, its sales unit. Free on a line with no product. */
  public static final Field<PostedSalesOrderLine, Long> UNIT_OF_MEASURE_ID = DEF.integer("unitOfMeasureId",
      "unit_of_measure_id", l -> l.unitOfMeasureId, (l, v) -> l.unitOfMeasureId = v).readOnly();
  /**
   * The line's unit and its conversion (§33.17): unitQuantity of the line's
   * unit = stockQuantity of the product's stock unit, as when the line was
   * made (SalesInvoiceService.fillUnit).
   */
  public static final Field<PostedSalesOrderLine, BigDecimal> UNIT_QUANTITY = DEF.quantity("unitQuantity",
      "unit_quantity", l -> l.unitQuantity, (l, v) -> l.unitQuantity = v).readOnly();
  public static final Field<PostedSalesOrderLine, BigDecimal> STOCK_QUANTITY = DEF.quantity("stockQuantity",
      "stock_quantity", l -> l.stockQuantity, (l, v) -> l.stockQuantity = v).readOnly();
  /** What PricingApi gave on the order's date, when the product is priced in the order's currency. */
  public static final Field<PostedSalesOrderLine, BigDecimal> LIST_PRICE = DEF.unitPrice("listPrice", "list_price",
      l -> l.listPrice, (l, v) -> l.listPrice = v).readOnly();
  /** The price charged before the discount: other than the list price, an override needing a reason. */
  public static final Field<PostedSalesOrderLine, BigDecimal> UNIT_PRICE = DEF.unitPrice("unitPrice", "unit_price",
      l -> l.unitPrice, (l, v) -> l.unitPrice = v).required().scale(4).readOnly();
  public static final Field<PostedSalesOrderLine, String> PRICE_OVERRIDE_REASON_CODE = DEF.string(
      "priceOverrideReasonCode", "price_override_reason_code", l -> l.priceOverrideReasonCode,
      (l, v) -> l.priceOverrideReasonCode = v).maxLength(20).readOnly();
  /** The line's discount, a percentage of quantity x unit price, or an amount for the line: one or the other. */
  public static final Field<PostedSalesOrderLine, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", l -> l.discountPercent, (l, v) -> l.discountPercent = v).scale(2).min("0").max("100").readOnly();
  public static final Field<PostedSalesOrderLine, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", l -> l.discountAmount, (l, v) -> l.discountAmount = v).min("0").readOnly();
  public static final Field<PostedSalesOrderLine, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", l -> l.discountReasonCode, (l, v) -> l.discountReasonCode = v).maxLength(20).readOnly();
  /** The line's share of the order's discount. */
  public static final Field<PostedSalesOrderLine, BigDecimal> ORDER_DISCOUNT_AMOUNT = DEF.amount(
      "orderDiscountAmount", "order_discount_amount", l -> l.orderDiscountAmount,
      (l, v) -> l.orderDiscountAmount = v).readOnly();
  public static final Field<PostedSalesOrderLine, String> TAX_CATEGORY_CODE = DEF.string("taxCategoryCode",
      "tax_category_code", l -> l.taxCategoryCode, (l, v) -> l.taxCategoryCode = v).required().maxLength(50).readOnly();
  public static final Field<PostedSalesOrderLine, BigDecimal> LINE_AMOUNT = DEF.amount("lineAmount", "line_amount",
      l -> l.lineAmount, (l, v) -> l.lineAmount = v).readOnly();
  public static final Field<PostedSalesOrderLine, BigDecimal> TAX_AMOUNT = DEF.amount("taxAmount", "tax_amount",
      l -> l.taxAmount, (l, v) -> l.taxAmount = v).readOnly();

  /** Who this line is allocated to (§33.11); none: the order's. */
  public static final Field<PostedSalesOrderLine, Long> SALES_STAFF_ID = DEF.integer("salesStaffId", "sales_staff_id",
      l -> l.salesStaffId, (l, v) -> l.salesStaffId = v).readOnly();


  /** The posted invoice this line went out on, and its line (§33.8): set by the order's posting; null: not posted. */
  public static final Field<PostedSalesOrderLine, Long> POSTED_INVOICE_ID = DEF.integer("postedInvoiceId",
      "posted_invoice_id", l -> l.postedInvoiceId, (l, v) -> l.postedInvoiceId = v).readOnly();
  public static final Field<PostedSalesOrderLine, Long> POSTED_INVOICE_LINE_ID = DEF.integer("postedInvoiceLineId",
      "posted_invoice_line_id", l -> l.postedInvoiceLineId, (l, v) -> l.postedInvoiceLineId = v).readOnly();
  public static final Field<PostedSalesOrderLine, Instant> POSTED_AT = DEF.instant("postedAt", "posted_at",
      l -> l.postedAt, (l, v) -> l.postedAt = v).readOnly();
  /** Cancelled with its customer order line (§33.15 step 9f1): kept, never posted, nothing reserved. */
  public static final Field<PostedSalesOrderLine, Instant> CANCELLED_AT = DEF.instant("cancelledAt", "cancelled_at",
      l -> l.cancelledAt, (l, v) -> l.cancelledAt = v).readOnly();

  public static final Relation<PostedSalesOrderLine, PostedSalesInvoice> POSTED_INVOICE_REL = DEF.manyToOne(
      "postedInvoice", () -> PostedSalesInvoice.DEF, "posted_invoice_id");
  public static final Relation<PostedSalesOrderLine, PostedSalesOrder> ORDER_REL = DEF.manyToOne("order",
      () -> PostedSalesOrder.DEF, "order_id");
  public static final Relation<PostedSalesOrderLine, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<PostedSalesOrderLine, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<PostedSalesOrderLine, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");

  /** In the order's currency: a unit price as given, the amounts rounded; lines in their position. */
  static {
    UNIT_PRICE.money(ORDER_REL, PostedSalesOrder.CURRENCY_ID);
    LIST_PRICE.money(ORDER_REL, PostedSalesOrder.CURRENCY_ID);
    DISCOUNT_AMOUNT.money(ORDER_REL, PostedSalesOrder.CURRENCY_ID).rounded();
    ORDER_DISCOUNT_AMOUNT.money(ORDER_REL, PostedSalesOrder.CURRENCY_ID).rounded();
    LINE_AMOUNT.money(ORDER_REL, PostedSalesOrder.CURRENCY_ID).rounded();
    TAX_AMOUNT.money(ORDER_REL, PostedSalesOrder.CURRENCY_ID).rounded();
    DEF.listColumns(LINE_NO, PRODUCT_ID, DESCRIPTION, QUANTITY, UNIT_PRICE, DISCOUNT_PERCENT, LINE_AMOUNT)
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
  private Long salesStaffId;
  private String taxCategoryCode;
  private BigDecimal lineAmount;
  private BigDecimal taxAmount;
  private Long postedInvoiceId;
  private Long postedInvoiceLineId;
  private Instant postedAt;
  private Instant cancelledAt;
}
