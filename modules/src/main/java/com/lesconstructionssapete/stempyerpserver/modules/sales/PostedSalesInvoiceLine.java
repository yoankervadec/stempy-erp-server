package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;

/**
 * A posted invoice's or credit note's line (docs/ARCHITECTURE.md §28.12): its
 * draft line as posting moved it, keeping its id, with its tax as posted and,
 * for an inventory line, its stock entry and cost. Read-only: only a
 * reassignment changes its sales staff.
 */
public final class PostedSalesInvoiceLine extends StandardEntity {

  public static final EntityDefinition<PostedSalesInvoiceLine> DEF = Entities.defineWithoutDelete(
      "postedSalesInvoiceLine", "posted_sales_invoice_lines", PostedSalesInvoiceLine::new);

  public static final Field<PostedSalesInvoiceLine, Long> INVOICE_ID = DEF.integer("invoiceId", "invoice_id",
      l -> l.invoiceId, (l, v) -> l.invoiceId = v).readOnly();
  public static final Field<PostedSalesInvoiceLine, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly();
  public static final Field<PostedSalesInvoiceLine, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      l -> l.productId, (l, v) -> l.productId = v).readOnly();
  /**
   * On a credit note of an invoice: the invoice line it credits. Its product,
   * description, unit, tax category and net price are the default; stock comes
   * back at the cost it left at (§30.7).
   */
  public static final Field<PostedSalesInvoiceLine, Long> CREDITED_LINE_ID = DEF.integer("creditedLineId",
      "credited_line_id", l -> l.creditedLineId, (l, v) -> l.creditedLineId = v).readOnly();
  /**
   * On a credit note, with creditedLineId: RETURN (the default) credits units
   * of the line as sold, its price, amount and taxes the server's, pro rata
   * of what remains of the line; PRICE credits money only, at the price
   * given, its taxes pro rata of the line's, without stock (§28.7, §33.10).
   * Null on any other line.
   */
  public static final Field<PostedSalesInvoiceLine, CreditKind> CREDIT_KIND = DEF.enumeration("creditKind", "credit_kind",
      CreditKind.class, l -> l.creditKind, (l, v) -> l.creditKind = v).readOnly();
  /**
   * On a credit note: an inventory line brings its goods back to the credit
   * note's location; unchecked, it credits money only (a price adjustment).
   * Ignored on an invoice.
   */
  public static final Field<PostedSalesInvoiceLine, Boolean> RETURN_TO_STOCK = DEF.bool("returnToStock",
      "return_to_stock", l -> l.returnToStock, (l, v) -> l.returnToStock = v).readOnly();
  public static final Field<PostedSalesInvoiceLine, String> DESCRIPTION = DEF.string("description", "description",
      l -> l.description, (l, v) -> l.description = v).maxLength(255).readOnly();
  public static final Field<PostedSalesInvoiceLine, BigDecimal> QUANTITY = DEF.quantity("quantity", "quantity",
      l -> l.quantity, (l, v) -> l.quantity = v).scale(4).readOnly();
  public static final Field<PostedSalesInvoiceLine, Long> UNIT_OF_MEASURE_ID = DEF.integer("unitOfMeasureId",
      "unit_of_measure_id", l -> l.unitOfMeasureId, (l, v) -> l.unitOfMeasureId = v).readOnly();
  /** The line's unit and its conversion (§33.17): unitQuantity of its unit = stockQuantity of the stock unit. */
  public static final Field<PostedSalesInvoiceLine, BigDecimal> UNIT_QUANTITY = DEF.quantity("unitQuantity",
      "unit_quantity", l -> l.unitQuantity, (l, v) -> l.unitQuantity = v).readOnly();
  public static final Field<PostedSalesInvoiceLine, BigDecimal> STOCK_QUANTITY = DEF.quantity("stockQuantity",
      "stock_quantity", l -> l.stockQuantity, (l, v) -> l.stockQuantity = v).readOnly();
  /** What PricingApi gave on the invoice's date, when the product is priced in the invoice's currency. */
  public static final Field<PostedSalesInvoiceLine, BigDecimal> LIST_PRICE = DEF.unitPrice("listPrice", "list_price",
      l -> l.listPrice, (l, v) -> l.listPrice = v).readOnly();
  /**
   * The past date the list price was taken from (§33.10: a POS line honouring
   * an ad, a quote or a flyer), with its PAST_PRICE reason; null: the
   * invoice date's price. Read only: the POS sets it.
   */
  public static final Field<PostedSalesInvoiceLine, LocalDate> PRICE_DATE = DEF.date("priceDate", "price_date",
      l -> l.priceDate, (l, v) -> l.priceDate = v).readOnly();
  public static final Field<PostedSalesInvoiceLine, String> PRICE_DATE_REASON_CODE = DEF.string("priceDateReasonCode",
      "price_date_reason_code", l -> l.priceDateReasonCode, (l, v) -> l.priceDateReasonCode = v).maxLength(20)
      .readOnly();
  /** The price charged before the discount: other than the list price, an override needing a reason. */
  public static final Field<PostedSalesInvoiceLine, BigDecimal> UNIT_PRICE = DEF.unitPrice("unitPrice", "unit_price",
      l -> l.unitPrice, (l, v) -> l.unitPrice = v).scale(4).readOnly();
  public static final Field<PostedSalesInvoiceLine, String> PRICE_OVERRIDE_REASON_CODE = DEF.string(
      "priceOverrideReasonCode", "price_override_reason_code", l -> l.priceOverrideReasonCode,
      (l, v) -> l.priceOverrideReasonCode = v).maxLength(20).readOnly();
  /** The line's discount, a percentage of quantity x unit price, or an amount for the line: one or the other. */
  public static final Field<PostedSalesInvoiceLine, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", l -> l.discountPercent, (l, v) -> l.discountPercent = v).scale(2).min("0").max("100").readOnly();
  public static final Field<PostedSalesInvoiceLine, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", l -> l.discountAmount, (l, v) -> l.discountAmount = v).min("0").readOnly();
  public static final Field<PostedSalesInvoiceLine, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", l -> l.discountReasonCode, (l, v) -> l.discountReasonCode = v).maxLength(20).readOnly();
  /** The line's share of the invoice's discount. */
  public static final Field<PostedSalesInvoiceLine, BigDecimal> ORDER_DISCOUNT_AMOUNT = DEF.amount(
      "orderDiscountAmount", "order_discount_amount", l -> l.orderDiscountAmount,
      (l, v) -> l.orderDiscountAmount = v).readOnly();
  public static final Field<PostedSalesInvoiceLine, String> TAX_CATEGORY_CODE = DEF.string("taxCategoryCode",
      "tax_category_code", l -> l.taxCategoryCode, (l, v) -> l.taxCategoryCode = v).maxLength(50).readOnly();
  public static final Field<PostedSalesInvoiceLine, BigDecimal> LINE_AMOUNT = DEF.amount("lineAmount", "line_amount",
      l -> l.lineAmount, (l, v) -> l.lineAmount = v).readOnly();
  public static final Field<PostedSalesInvoiceLine, BigDecimal> TAX_AMOUNT = DEF.amount("taxAmount", "tax_amount",
      l -> l.taxAmount, (l, v) -> l.taxAmount = v).readOnly();

  /** Who this line is allocated to (§33.11); none: the invoice's. Posting writes the one that applied. */
  public static final Field<PostedSalesInvoiceLine, Long> SALES_STAFF_ID = DEF.integer("salesStaffId", "sales_staff_id",
      l -> l.salesStaffId, (l, v) -> l.salesStaffId = v).readOnly();

  // set at posting (§30.8): the line's stock entry and its cost in the base currency
  public static final Field<PostedSalesInvoiceLine, Long> INVENTORY_ENTRY_ID = DEF.integer("inventoryEntryId",
      "inventory_entry_id", l -> l.inventoryEntryId, (l, v) -> l.inventoryEntryId = v).readOnly();
  public static final Field<PostedSalesInvoiceLine, BigDecimal> COST_AMOUNT = DEF.amount("costAmount", "cost_amount",
      l -> l.costAmount, (l, v) -> l.costAmount = v).readOnly().readPermission(ItemsApi.COST_READ);

  public static final Relation<PostedSalesInvoiceLine, PostedSalesInvoice> INVOICE_REL = DEF.manyToOne("invoice",
      () -> PostedSalesInvoice.DEF, "invoice_id");
  public static final Relation<PostedSalesInvoiceLine, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<PostedSalesInvoiceLine, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<PostedSalesInvoiceLine, PostedSalesInvoiceLine> CREDITED_LINE_REL = DEF.manyToOne(
      "creditedLine", () -> PostedSalesInvoiceLine.DEF, "credited_line_id");
  public static final Relation<PostedSalesInvoiceLine, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");

  /** In the invoice's currency: a unit price as given, the amounts rounded; lines in their position. */
  static {
    UNIT_PRICE.money(INVOICE_REL, PostedSalesInvoice.CURRENCY_ID);
    LIST_PRICE.money(INVOICE_REL, PostedSalesInvoice.CURRENCY_ID);
    DISCOUNT_AMOUNT.money(INVOICE_REL, PostedSalesInvoice.CURRENCY_ID).rounded();
    ORDER_DISCOUNT_AMOUNT.money(INVOICE_REL, PostedSalesInvoice.CURRENCY_ID).rounded();
    PRICE_OVERRIDE_REASON_CODE.quickEntry(false);
    COST_AMOUNT.money().rounded(); // the base currency
    CREDITED_LINE_ID.quickEntry(false); // only on a credit note
    CREDIT_KIND.quickEntry(false);
    RETURN_TO_STOCK.quickEntry(false);
    for (Field<PostedSalesInvoiceLine, BigDecimal> f : List.of(ORDER_DISCOUNT_AMOUNT, LINE_AMOUNT, TAX_AMOUNT)) {
      f.defaultValue(BigDecimal.ZERO);
    }
    LINE_AMOUNT.money(INVOICE_REL, PostedSalesInvoice.CURRENCY_ID).rounded();
    TAX_AMOUNT.money(INVOICE_REL, PostedSalesInvoice.CURRENCY_ID).rounded();
    DEF.listColumns(LINE_NO, PRODUCT_ID, DESCRIPTION, QUANTITY, UNIT_PRICE, DISCOUNT_PERCENT, LINE_AMOUNT)
        .defaultSort(SortKey.asc(LINE_NO));
  }

  private Long invoiceId;
  private Long lineNo;
  private Long productId;
  private Long creditedLineId;
  private CreditKind creditKind;
  private Boolean returnToStock;
  private Long inventoryEntryId;
  private BigDecimal costAmount;
  private String description;
  private BigDecimal quantity;
  private Long unitOfMeasureId;
  private BigDecimal unitQuantity;
  private BigDecimal stockQuantity;
  private BigDecimal listPrice;
  private BigDecimal unitPrice;
  private String priceOverrideReasonCode;
  private LocalDate priceDate;
  private String priceDateReasonCode;
  private BigDecimal discountPercent;
  private BigDecimal discountAmount;
  private String discountReasonCode;
  private BigDecimal orderDiscountAmount;
  private Long salesStaffId;
  private String taxCategoryCode;
  private BigDecimal lineAmount;
  private BigDecimal taxAmount;
}
