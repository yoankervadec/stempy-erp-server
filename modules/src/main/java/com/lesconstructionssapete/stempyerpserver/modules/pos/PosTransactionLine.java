package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Location;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PostedSalesInvoiceLine;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A line of a POS transaction (docs/ARCHITECTURE.md §33.4): a product, by
 * barcode or search, its quantity, and the cashier's price override and
 * discount with their reasons (§32.5, step 4f). Everything else is the
 * server's: the description, unit and tax category from the product, the
 * list price from PricingApi on the business date, the amounts, the share of
 * the cart's discount, the approver. A SALE line is in the unit its barcode
 * was scanned in, else the product's sales unit, or in any sellable unit of
 * the product the till names (§33.15 step 6b); its conversion to the stock
 * unit is the one in force when the unit was chosen (§33.17).
 */
public final class PosTransactionLine extends StandardEntity {

  public static final EntityDefinition<PosTransactionLine> DEF = Entities.define("posTransactionLine",
      "pos_transaction_lines", PosTransactionLine::new);

  public static final Field<PosTransactionLine, Long> TRANSACTION_ID = DEF.integer("transactionId",
      "transaction_id", l -> l.transactionId, (l, v) -> l.transactionId = v).required().immutable();
  public static final Field<PosTransactionLine, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly();
  /** SALE (the default), RETURN or PRICE_ADJUSTMENT, given when the line is added (§33.10). */
  public static final Field<PosTransactionLine, LineKind> LINE_KIND = DEF.enumeration("lineKind", "line_kind",
      LineKind.class, l -> l.lineKind, (l, v) -> l.lineKind = v).immutable();
  /**
   * A RETURN's: the SALE line of a completed transaction it brings back
   * (§33.10). Its product, description, unit, tax category, sales staff and
   * price are that line's, as it was paid for. A PRICE_ADJUSTMENT's: the
   * SALE line whose price dropped since (step 5c).
   */
  public static final Field<PosTransactionLine, Long> RETURN_OF_LINE_ID = DEF.integer("returnOfLineId",
      "return_of_line_id", l -> l.returnOfLineId, (l, v) -> l.returnOfLineId = v).immutable();
  /**
   * A RETURN's: the location of the store's site its goods go back to. A SALE line of an order's (step
   * 9d1): the sellable location of the store's site its stock comes from. None: the cart's (the store's default).
   */
  public static final Field<PosTransactionLine, Long> LOCATION_ID = DEF.integer("locationId", "location_id",
      l -> l.locationId, (l, v) -> l.locationId = v);
  /**
   * A change cart's copy of the order line it replaces (§33.15 step 9f2):
   * the line's product, unit and quantity, its price as taken unless
   * overridden, its source changeable. Put there by the order-change route.
   */
  public static final Field<PosTransactionLine, Long> REPLACES_ORDER_LINE_ID = DEF.integer("replacesOrderLineId",
      "replaces_order_line_id", l -> l.replacesOrderLineId, (l, v) -> l.replacesOrderLineId = v).immutable();
  public static final Field<PosTransactionLine, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      l -> l.productId, (l, v) -> l.productId = v).required().immutable();
  /** The barcode scanned, as stored; none when the product was searched or typed. */
  public static final Field<PosTransactionLine, String> BARCODE = DEF.string("barcode", "barcode",
      l -> l.barcode, (l, v) -> l.barcode = v).immutable().maxLength(48);
  public static final Field<PosTransactionLine, String> DESCRIPTION = DEF.string("description", "description",
      l -> l.description, (l, v) -> l.description = v).readOnly();
  public static final Field<PosTransactionLine, BigDecimal> QUANTITY = DEF.quantity("quantity", "quantity",
      l -> l.quantity, (l, v) -> l.quantity = v).required();
  /**
   * A sellable unit of the product (§33.17): none given, the scan's or the
   * sales unit. A RETURN or PRICE_ADJUSTMENT is in the unit of the line it
   * credits, which never changes.
   */
  public static final Field<PosTransactionLine, Long> UNIT_OF_MEASURE_ID = DEF.integer("unitOfMeasureId",
      "unit_of_measure_id", l -> l.unitOfMeasureId, (l, v) -> l.unitOfMeasureId = v);
  /** unitQuantity of the line's unit = stockQuantity of the product's stock unit (§33.17). */
  public static final Field<PosTransactionLine, BigDecimal> UNIT_QUANTITY = DEF.quantity("unitQuantity",
      "unit_quantity", l -> l.unitQuantity, (l, v) -> l.unitQuantity = v).readOnly();
  public static final Field<PosTransactionLine, BigDecimal> STOCK_QUANTITY = DEF.quantity("stockQuantity",
      "stock_quantity", l -> l.stockQuantity, (l, v) -> l.stockQuantity = v).readOnly();
  /** The product's price on the business date, per its price unit. */
  public static final Field<PosTransactionLine, BigDecimal> PRICE_UNIT_PRICE = DEF.unitPrice("priceUnitPrice",
      "price_unit_price", l -> l.priceUnitPrice, (l, v) -> l.priceUnitPrice = v).readOnly();
  /** That price in the line's unit, to the cent: what the line charges unless overridden. */
  public static final Field<PosTransactionLine, BigDecimal> LIST_PRICE = DEF.unitPrice("listPrice", "list_price",
      l -> l.listPrice, (l, v) -> l.listPrice = v).readOnly();
  /**
   * A SALE line's past price (§33.10, step 5c): the list price is the
   * product's on this date, not today's; null: today's. Set by the historical
   * price action (pos.price.historical, or an approval), with a reason.
   */
  public static final Field<PosTransactionLine, LocalDate> PRICE_DATE = DEF.date("priceDate", "price_date",
      l -> l.priceDate, (l, v) -> l.priceDate = v);
  /** Why the line takes a past price: an enabled PAST_PRICE reason code, required with priceDate. */
  public static final Field<PosTransactionLine, String> PRICE_DATE_REASON_CODE = DEF.string("priceDateReasonCode",
      "price_date_reason_code", l -> l.priceDateReasonCode, (l, v) -> l.priceDateReasonCode = v).maxLength(20);
  /** Who approved the past price when the cashier lacks pos.price.historical; none: the cashier holds it. */
  public static final Field<PosTransactionLine, Long> PRICE_DATE_APPROVED_BY_EMPLOYEE_ID = DEF.integer(
      "priceDateApprovedByEmployeeId", "price_date_approved_by_employee_id", l -> l.priceDateApprovedByEmployeeId,
      (l, v) -> l.priceDateApprovedByEmployeeId = v).readOnly();
  /**
   * A quoted sale line's (§33.15 step 9c): the date its quote was saved. Its
   * list price is then the one saved, on every later save, its sale
   * included, while its unit and its price date stay; null: priced on every
   * save.
   */
  public static final Field<PosTransactionLine, LocalDate> QUOTED_ON = DEF.date("quotedOn", "quoted_on",
      l -> l.quotedOn, (l, v) -> l.quotedOn = v).readOnly();
  /**
   * The price charged before the discount: the list price, or an override,
   * kept while the line has a price override reason (§32.5, step 4f).
   */
  public static final Field<PosTransactionLine, BigDecimal> UNIT_PRICE = DEF.unitPrice("unitPrice", "unit_price",
      l -> l.unitPrice, (l, v) -> l.unitPrice = v).min("0");
  public static final Field<PosTransactionLine, String> PRICE_OVERRIDE_REASON_CODE = DEF.string(
      "priceOverrideReasonCode", "price_override_reason_code", l -> l.priceOverrideReasonCode,
      (l, v) -> l.priceOverrideReasonCode = v).maxLength(20);
  /** The line's discount, a percentage of quantity x unit price, or an amount for the line: one or the other. */
  public static final Field<PosTransactionLine, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", l -> l.discountPercent, (l, v) -> l.discountPercent = v).scale(2).min("0").max("100");
  public static final Field<PosTransactionLine, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", l -> l.discountAmount, (l, v) -> l.discountAmount = v).min("0");
  public static final Field<PosTransactionLine, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", l -> l.discountReasonCode, (l, v) -> l.discountReasonCode = v).maxLength(20);
  /** The line's share of the cart's discount. */
  public static final Field<PosTransactionLine, BigDecimal> ORDER_DISCOUNT_AMOUNT = DEF.amount(
      "orderDiscountAmount", "order_discount_amount", l -> l.orderDiscountAmount,
      (l, v) -> l.orderDiscountAmount = v).readOnly();
  /** Who approved what the line asks above the cashier's limits (§33.15 step 4f); none: within them. */
  public static final Field<PosTransactionLine, Long> APPROVED_BY_EMPLOYEE_ID = DEF.integer(
      "approvedByEmployeeId", "approved_by_employee_id", l -> l.approvedByEmployeeId,
      (l, v) -> l.approvedByEmployeeId = v).readOnly();
  public static final Field<PosTransactionLine, String> TAX_CATEGORY_CODE = DEF.string("taxCategoryCode",
      "tax_category_code", l -> l.taxCategoryCode, (l, v) -> l.taxCategoryCode = v).readOnly();
  public static final Field<PosTransactionLine, BigDecimal> LINE_AMOUNT = DEF.amount("lineAmount", "line_amount",
      l -> l.lineAmount, (l, v) -> l.lineAmount = v).readOnly();
  public static final Field<PosTransactionLine, BigDecimal> TAX_AMOUNT = DEF.amount("taxAmount", "tax_amount",
      l -> l.taxAmount, (l, v) -> l.taxAmount = v).readOnly();
  /** Who this line is allocated to (§33.11); none: the transaction's. A RETURN's is the line it brings back's. */
  public static final Field<PosTransactionLine, Long> SALES_STAFF_ID = DEF.integer("salesStaffId",
      "sales_staff_id", l -> l.salesStaffId, (l, v) -> l.salesStaffId = v);
  /** Once completed: the invoice line (a SALE) or credit note line (a RETURN) it was posted as. */
  public static final Field<PosTransactionLine, Long> POSTED_LINE_ID = DEF.integer("postedLineId",
      "posted_line_id", l -> l.postedLineId, (l, v) -> l.postedLineId = v).readOnly();

  public static final Relation<PosTransactionLine, PosTransaction> TRANSACTION_REL = DEF.manyToOne("transaction",
      () -> PosTransaction.DEF, "transaction_id");
  public static final Relation<PosTransactionLine, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<PosTransactionLine, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");
  public static final Relation<PosTransactionLine, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<PosTransactionLine, Employee> APPROVED_BY_REL = DEF.manyToOne("approvedByEmployee",
      () -> Employee.DEF, "approved_by_employee_id");
  public static final Relation<PosTransactionLine, Employee> PRICE_DATE_APPROVED_BY_REL = DEF.manyToOne(
      "priceDateApprovedByEmployee", () -> Employee.DEF, "price_date_approved_by_employee_id");
  public static final Relation<PosTransactionLine, PosTransactionLine> RETURN_OF_REL = DEF.manyToOne("returnOf",
      () -> PosTransactionLine.DEF, "return_of_line_id");
  public static final Relation<PosTransactionLine, Location> LOCATION_REL = DEF.manyToOne("location",
      () -> Location.DEF, "location_id");
  public static final Relation<PosTransactionLine, PostedSalesInvoiceLine> POSTED_LINE_REL = DEF.manyToOne(
      "postedLine", () -> PostedSalesInvoiceLine.DEF, "posted_line_id");

  static {
    LINE_KIND.defaultValue(LineKind.SALE);
    for (Field<PosTransactionLine, BigDecimal> f : List.of(PRICE_UNIT_PRICE, LIST_PRICE, UNIT_PRICE)) {
      f.money(TRANSACTION_REL, PosTransaction.CURRENCY_ID);
    }
    for (Field<PosTransactionLine, BigDecimal> f : List.of(DISCOUNT_AMOUNT, ORDER_DISCOUNT_AMOUNT)) {
      f.money(TRANSACTION_REL, PosTransaction.CURRENCY_ID).rounded();
    }
    ORDER_DISCOUNT_AMOUNT.defaultValue(BigDecimal.ZERO);
    for (Field<PosTransactionLine, BigDecimal> f : List.of(LINE_AMOUNT, TAX_AMOUNT)) {
      f.money(TRANSACTION_REL, PosTransaction.CURRENCY_ID).rounded();
      f.defaultValue(BigDecimal.ZERO);
    }
    DEF.listColumns(LINE_NO, PRODUCT_ID, DESCRIPTION, QUANTITY, UNIT_PRICE, DISCOUNT_PERCENT, LINE_AMOUNT)
        .defaultSort(SortKey.asc(LINE_NO));
  }

  private Long transactionId;
  private Long lineNo;
  private LineKind lineKind;
  private Long returnOfLineId;
  private Long locationId;
  private Long productId;
  private String barcode;
  private String description;
  private BigDecimal quantity;
  private Long replacesOrderLineId;
  private Long unitOfMeasureId;
  private BigDecimal unitQuantity;
  private BigDecimal stockQuantity;
  private BigDecimal priceUnitPrice;
  private BigDecimal listPrice;
  private LocalDate priceDate;
  private String priceDateReasonCode;
  private Long priceDateApprovedByEmployeeId;
  private LocalDate quotedOn;
  private BigDecimal unitPrice;
  private String priceOverrideReasonCode;
  private BigDecimal discountPercent;
  private BigDecimal discountAmount;
  private String discountReasonCode;
  private BigDecimal orderDiscountAmount;
  private Long approvedByEmployeeId;
  private String taxCategoryCode;
  private BigDecimal lineAmount;
  private BigDecimal taxAmount;
  private Long salesStaffId;
  private Long postedLineId;
}
