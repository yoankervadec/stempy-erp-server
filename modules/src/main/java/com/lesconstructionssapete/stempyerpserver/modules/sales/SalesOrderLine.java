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
 * A sales order's line (docs/ARCHITECTURE.md §33.8), as an invoice's line is
 * (§28.3): a product or free text, quantity x unit price in the order's
 * currency, less its discount and its share of the order's discount (§32.5).
 * Description, unit, price and tax category start from the product when left
 * out; the line number, list price, amount and tax are computed. An inventory
 * line wants quantity x stockQuantity / unitQuantity of the stock unit at the
 * order's location (§30.5).
 */
public final class SalesOrderLine extends StandardEntity {

  public static final EntityDefinition<SalesOrderLine> DEF = Entities.define("salesOrderLine",
      "sales_order_lines", SalesOrderLine::new);

  public static final Field<SalesOrderLine, Long> ORDER_ID = DEF.integer("orderId", "order_id",
      l -> l.orderId, (l, v) -> l.orderId = v).required().immutable();
  public static final Field<SalesOrderLine, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly();
  public static final Field<SalesOrderLine, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      l -> l.productId, (l, v) -> l.productId = v);
  public static final Field<SalesOrderLine, String> DESCRIPTION = DEF.string("description", "description",
      l -> l.description, (l, v) -> l.description = v).required().maxLength(255);
  public static final Field<SalesOrderLine, BigDecimal> QUANTITY = DEF.quantity("quantity", "quantity",
      l -> l.quantity, (l, v) -> l.quantity = v).required().scale(4);
  /** A sellable unit of the product (§33.17); left out, its sales unit. Free on a line with no product. */
  public static final Field<SalesOrderLine, Long> UNIT_OF_MEASURE_ID = DEF.integer("unitOfMeasureId",
      "unit_of_measure_id", l -> l.unitOfMeasureId, (l, v) -> l.unitOfMeasureId = v);
  /**
   * The line's unit and its conversion (§33.17): unitQuantity of the line's
   * unit = stockQuantity of the product's stock unit, as when the line was
   * made (SalesInvoiceService.fillUnit).
   */
  public static final Field<SalesOrderLine, BigDecimal> UNIT_QUANTITY = DEF.quantity("unitQuantity",
      "unit_quantity", l -> l.unitQuantity, (l, v) -> l.unitQuantity = v).readOnly();
  public static final Field<SalesOrderLine, BigDecimal> STOCK_QUANTITY = DEF.quantity("stockQuantity",
      "stock_quantity", l -> l.stockQuantity, (l, v) -> l.stockQuantity = v).readOnly();
  /** What PricingApi gave on the order's date, when the product is priced in the order's currency. */
  public static final Field<SalesOrderLine, BigDecimal> LIST_PRICE = DEF.unitPrice("listPrice", "list_price",
      l -> l.listPrice, (l, v) -> l.listPrice = v).readOnly();
  /** The price charged before the discount: other than the list price, an override needing a reason. */
  public static final Field<SalesOrderLine, BigDecimal> UNIT_PRICE = DEF.unitPrice("unitPrice", "unit_price",
      l -> l.unitPrice, (l, v) -> l.unitPrice = v).required().scale(4);
  public static final Field<SalesOrderLine, String> PRICE_OVERRIDE_REASON_CODE = DEF.string(
      "priceOverrideReasonCode", "price_override_reason_code", l -> l.priceOverrideReasonCode,
      (l, v) -> l.priceOverrideReasonCode = v).maxLength(20);
  /** The line's discount, a percentage of quantity x unit price, or an amount for the line: one or the other. */
  public static final Field<SalesOrderLine, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", l -> l.discountPercent, (l, v) -> l.discountPercent = v).scale(2).min("0").max("100");
  public static final Field<SalesOrderLine, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", l -> l.discountAmount, (l, v) -> l.discountAmount = v).min("0");
  public static final Field<SalesOrderLine, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", l -> l.discountReasonCode, (l, v) -> l.discountReasonCode = v).maxLength(20);
  /** The line's share of the order's discount. */
  public static final Field<SalesOrderLine, BigDecimal> ORDER_DISCOUNT_AMOUNT = DEF.amount(
      "orderDiscountAmount", "order_discount_amount", l -> l.orderDiscountAmount,
      (l, v) -> l.orderDiscountAmount = v).readOnly();
  public static final Field<SalesOrderLine, String> TAX_CATEGORY_CODE = DEF.string("taxCategoryCode",
      "tax_category_code", l -> l.taxCategoryCode, (l, v) -> l.taxCategoryCode = v).required().maxLength(50);
  public static final Field<SalesOrderLine, BigDecimal> LINE_AMOUNT = DEF.amount("lineAmount", "line_amount",
      l -> l.lineAmount, (l, v) -> l.lineAmount = v).readOnly();
  public static final Field<SalesOrderLine, BigDecimal> TAX_AMOUNT = DEF.amount("taxAmount", "tax_amount",
      l -> l.taxAmount, (l, v) -> l.taxAmount = v).readOnly();

  /** Who this line is allocated to (§33.11); none: the order's. */
  public static final Field<SalesOrderLine, Long> SALES_STAFF_ID = DEF.integer("salesStaffId", "sales_staff_id",
      l -> l.salesStaffId, (l, v) -> l.salesStaffId = v);


  /** The posted invoice this line went out on, and its line (§33.8): set by the order's posting; null: not posted. */
  public static final Field<SalesOrderLine, Long> POSTED_INVOICE_ID = DEF.integer("postedInvoiceId",
      "posted_invoice_id", l -> l.postedInvoiceId, (l, v) -> l.postedInvoiceId = v).readOnly();
  public static final Field<SalesOrderLine, Long> POSTED_INVOICE_LINE_ID = DEF.integer("postedInvoiceLineId",
      "posted_invoice_line_id", l -> l.postedInvoiceLineId, (l, v) -> l.postedInvoiceLineId = v).readOnly();
  public static final Field<SalesOrderLine, Instant> POSTED_AT = DEF.instant("postedAt", "posted_at",
      l -> l.postedAt, (l, v) -> l.postedAt = v).readOnly();
  /** Cancelled with its customer order line (§33.15 step 9f1): kept, never posted, nothing reserved. */
  public static final Field<SalesOrderLine, Instant> CANCELLED_AT = DEF.instant("cancelledAt", "cancelled_at",
      l -> l.cancelledAt, (l, v) -> l.cancelledAt = v).readOnly();

  public static final Relation<SalesOrderLine, PostedSalesInvoice> POSTED_INVOICE_REL = DEF.manyToOne(
      "postedInvoice", () -> PostedSalesInvoice.DEF, "posted_invoice_id");
  public static final Relation<SalesOrderLine, SalesOrder> ORDER_REL = DEF.manyToOne("order",
      () -> SalesOrder.DEF, "order_id");
  public static final Relation<SalesOrderLine, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<SalesOrderLine, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<SalesOrderLine, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");

  /** In the order's currency: a unit price as given, the amounts rounded; lines in their position. */
  static {
    UNIT_QUANTITY.defaultValue(BigDecimal.ONE);
    STOCK_QUANTITY.defaultValue(BigDecimal.ONE);
    UNIT_PRICE.money(ORDER_REL, SalesOrder.CURRENCY_ID);
    LIST_PRICE.money(ORDER_REL, SalesOrder.CURRENCY_ID);
    DISCOUNT_AMOUNT.money(ORDER_REL, SalesOrder.CURRENCY_ID).rounded();
    ORDER_DISCOUNT_AMOUNT.money(ORDER_REL, SalesOrder.CURRENCY_ID).rounded();
    PRICE_OVERRIDE_REASON_CODE.quickEntry(false);
    for (Field<SalesOrderLine, BigDecimal> f : List.of(ORDER_DISCOUNT_AMOUNT, LINE_AMOUNT, TAX_AMOUNT)) {
      f.defaultValue(BigDecimal.ZERO);
    }
    LINE_AMOUNT.money(ORDER_REL, SalesOrder.CURRENCY_ID).rounded();
    TAX_AMOUNT.money(ORDER_REL, SalesOrder.CURRENCY_ID).rounded();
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
