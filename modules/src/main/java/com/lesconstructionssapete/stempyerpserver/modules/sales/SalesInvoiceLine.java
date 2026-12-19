package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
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
 * A sales invoice's line (docs/ARCHITECTURE.md §28.3): a product or free
 * text, quantity x unit price in the invoice's currency, less its discount
 * and its share of the invoice's discount (§32.5). Description, unit, price
 * and tax category start from the product when left out; the line number,
 * list price, amount and tax are computed.
 */
public final class SalesInvoiceLine extends StandardEntity {

  public static final EntityDefinition<SalesInvoiceLine> DEF = Entities.define("salesInvoiceLine",
      "sales_invoice_lines", SalesInvoiceLine::new);

  public static final Field<SalesInvoiceLine, Long> INVOICE_ID = DEF.integer("invoiceId", "invoice_id",
      l -> l.invoiceId, (l, v) -> l.invoiceId = v).required().immutable();
  public static final Field<SalesInvoiceLine, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly();
  public static final Field<SalesInvoiceLine, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      l -> l.productId, (l, v) -> l.productId = v);
  /**
   * On a credit note of an invoice: the invoice line it credits. Its product,
   * description, unit, tax category and net price are the default; stock comes
   * back at the cost it left at (§30.7).
   */
  public static final Field<SalesInvoiceLine, Long> CREDITED_LINE_ID = DEF.integer("creditedLineId",
      "credited_line_id", l -> l.creditedLineId, (l, v) -> l.creditedLineId = v);
  /**
   * On a credit note, with creditedLineId: RETURN (the default) credits units
   * of the line as sold, its price, amount and taxes the server's, pro rata
   * of what remains of the line; PRICE credits money only, at the price
   * given, its taxes pro rata of the line's, without stock (§28.7, §33.10).
   * Null on any other line.
   */
  public static final Field<SalesInvoiceLine, CreditKind> CREDIT_KIND = DEF.enumeration("creditKind", "credit_kind",
      CreditKind.class, l -> l.creditKind, (l, v) -> l.creditKind = v);
  /**
   * On a credit note: an inventory line brings its goods back to the credit
   * note's location; unchecked, it credits money only (a price adjustment).
   * Ignored on an invoice.
   */
  public static final Field<SalesInvoiceLine, Boolean> RETURN_TO_STOCK = DEF.bool("returnToStock",
      "return_to_stock", l -> l.returnToStock, (l, v) -> l.returnToStock = v);
  public static final Field<SalesInvoiceLine, String> DESCRIPTION = DEF.string("description", "description",
      l -> l.description, (l, v) -> l.description = v).required().maxLength(255);
  public static final Field<SalesInvoiceLine, BigDecimal> QUANTITY = DEF.quantity("quantity", "quantity",
      l -> l.quantity, (l, v) -> l.quantity = v).required().scale(4);
  /** A sellable unit of the product (§33.17); left out, its sales unit. Free on a line with no product. */
  public static final Field<SalesInvoiceLine, Long> UNIT_OF_MEASURE_ID = DEF.integer("unitOfMeasureId",
      "unit_of_measure_id", l -> l.unitOfMeasureId, (l, v) -> l.unitOfMeasureId = v);
  /**
   * The line's unit and its conversion (§33.17): unitQuantity of the line's
   * unit = stockQuantity of the product's stock unit, as when the line was
   * made (SalesInvoiceService.fillUnit); a POS sale's lines take its
   * cart's, a credited line the line it credits.
   */
  public static final Field<SalesInvoiceLine, BigDecimal> UNIT_QUANTITY = DEF.quantity("unitQuantity",
      "unit_quantity", l -> l.unitQuantity, (l, v) -> l.unitQuantity = v).readOnly();
  public static final Field<SalesInvoiceLine, BigDecimal> STOCK_QUANTITY = DEF.quantity("stockQuantity",
      "stock_quantity", l -> l.stockQuantity, (l, v) -> l.stockQuantity = v).readOnly();
  /** What PricingApi gave on the invoice's date, when the product is priced in the invoice's currency. */
  public static final Field<SalesInvoiceLine, BigDecimal> LIST_PRICE = DEF.unitPrice("listPrice", "list_price",
      l -> l.listPrice, (l, v) -> l.listPrice = v).readOnly();
  /**
   * The past date the list price was taken from (§33.10: a POS line honouring
   * an ad, a quote or a flyer), with its PAST_PRICE reason; null: the
   * invoice date's price. Read only: the POS sets it.
   */
  public static final Field<SalesInvoiceLine, LocalDate> PRICE_DATE = DEF.date("priceDate", "price_date",
      l -> l.priceDate, (l, v) -> l.priceDate = v).readOnly();
  public static final Field<SalesInvoiceLine, String> PRICE_DATE_REASON_CODE = DEF.string("priceDateReasonCode",
      "price_date_reason_code", l -> l.priceDateReasonCode, (l, v) -> l.priceDateReasonCode = v).maxLength(20)
      .readOnly();
  /** The price charged before the discount: other than the list price, an override needing a reason. */
  public static final Field<SalesInvoiceLine, BigDecimal> UNIT_PRICE = DEF.unitPrice("unitPrice", "unit_price",
      l -> l.unitPrice, (l, v) -> l.unitPrice = v).required().scale(4);
  public static final Field<SalesInvoiceLine, String> PRICE_OVERRIDE_REASON_CODE = DEF.string(
      "priceOverrideReasonCode", "price_override_reason_code", l -> l.priceOverrideReasonCode,
      (l, v) -> l.priceOverrideReasonCode = v).maxLength(20);
  /** The line's discount, a percentage of quantity x unit price, or an amount for the line: one or the other. */
  public static final Field<SalesInvoiceLine, BigDecimal> DISCOUNT_PERCENT = DEF.percent("discountPercent",
      "discount_percent", l -> l.discountPercent, (l, v) -> l.discountPercent = v).scale(2).min("0").max("100");
  public static final Field<SalesInvoiceLine, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", l -> l.discountAmount, (l, v) -> l.discountAmount = v).min("0");
  public static final Field<SalesInvoiceLine, String> DISCOUNT_REASON_CODE = DEF.string("discountReasonCode",
      "discount_reason_code", l -> l.discountReasonCode, (l, v) -> l.discountReasonCode = v).maxLength(20);
  /** The line's share of the invoice's discount. */
  public static final Field<SalesInvoiceLine, BigDecimal> ORDER_DISCOUNT_AMOUNT = DEF.amount(
      "orderDiscountAmount", "order_discount_amount", l -> l.orderDiscountAmount,
      (l, v) -> l.orderDiscountAmount = v).readOnly();
  public static final Field<SalesInvoiceLine, String> TAX_CATEGORY_CODE = DEF.string("taxCategoryCode",
      "tax_category_code", l -> l.taxCategoryCode, (l, v) -> l.taxCategoryCode = v).required().maxLength(50);
  public static final Field<SalesInvoiceLine, BigDecimal> LINE_AMOUNT = DEF.amount("lineAmount", "line_amount",
      l -> l.lineAmount, (l, v) -> l.lineAmount = v).readOnly();
  public static final Field<SalesInvoiceLine, BigDecimal> TAX_AMOUNT = DEF.amount("taxAmount", "tax_amount",
      l -> l.taxAmount, (l, v) -> l.taxAmount = v).readOnly();

  /** Who this line is allocated to (§33.11); none: the invoice's. Posting writes the one that applied. */
  public static final Field<SalesInvoiceLine, Long> SALES_STAFF_ID = DEF.integer("salesStaffId", "sales_staff_id",
      l -> l.salesStaffId, (l, v) -> l.salesStaffId = v);


  public static final Relation<SalesInvoiceLine, SalesInvoice> INVOICE_REL = DEF.manyToOne("invoice",
      () -> SalesInvoice.DEF, "invoice_id");
  public static final Relation<SalesInvoiceLine, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<SalesInvoiceLine, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<SalesInvoiceLine, PostedSalesInvoiceLine> CREDITED_LINE_REL = DEF.manyToOne(
      "creditedLine", () -> PostedSalesInvoiceLine.DEF, "credited_line_id");
  public static final Relation<SalesInvoiceLine, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");

  /** In the invoice's currency: a unit price as given, the amounts rounded; lines in their position. */
  static {
    UNIT_QUANTITY.defaultValue(BigDecimal.ONE);
    STOCK_QUANTITY.defaultValue(BigDecimal.ONE);
    UNIT_PRICE.money(INVOICE_REL, SalesInvoice.CURRENCY_ID);
    LIST_PRICE.money(INVOICE_REL, SalesInvoice.CURRENCY_ID);
    DISCOUNT_AMOUNT.money(INVOICE_REL, SalesInvoice.CURRENCY_ID).rounded();
    ORDER_DISCOUNT_AMOUNT.money(INVOICE_REL, SalesInvoice.CURRENCY_ID).rounded();
    PRICE_OVERRIDE_REASON_CODE.quickEntry(false);
    RETURN_TO_STOCK.defaultValue(Boolean.TRUE);
    CREDITED_LINE_ID.quickEntry(false); // only on a credit note
    CREDIT_KIND.quickEntry(false);
    RETURN_TO_STOCK.quickEntry(false);
    for (Field<SalesInvoiceLine, BigDecimal> f : List.of(ORDER_DISCOUNT_AMOUNT, LINE_AMOUNT, TAX_AMOUNT)) {
      f.defaultValue(BigDecimal.ZERO);
    }
    LINE_AMOUNT.money(INVOICE_REL, SalesInvoice.CURRENCY_ID).rounded();
    TAX_AMOUNT.money(INVOICE_REL, SalesInvoice.CURRENCY_ID).rounded();
    DEF.listColumns(LINE_NO, PRODUCT_ID, DESCRIPTION, QUANTITY, UNIT_PRICE, DISCOUNT_PERCENT, LINE_AMOUNT)
        .defaultSort(SortKey.asc(LINE_NO));
  }

  private Long invoiceId;
  private Long lineNo;
  private Long productId;
  private Long creditedLineId;
  private CreditKind creditKind;
  private Boolean returnToStock;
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
