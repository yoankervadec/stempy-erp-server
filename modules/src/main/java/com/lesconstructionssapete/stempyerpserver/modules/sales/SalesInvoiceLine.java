package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A sales invoice's line (docs/ARCHITECTURE.md §28.3): a product or free
 * text, quantity x unit price in the invoice's currency. Description, unit,
 * price and tax category start from the product when left out; the line
 * number, amount and tax are computed.
 */
public final class SalesInvoiceLine extends StandardEntity {

  public static final EntityDefinition<SalesInvoiceLine> DEF = Entities.define("salesInvoiceLine",
      "sales_invoice_lines", SalesInvoiceLine::new);

  public static final Field<SalesInvoiceLine, Long> INVOICE_ID = DEF.integer("invoiceId", "invoice_id",
      l -> l.invoiceId, (l, v) -> l.invoiceId = v).required().immutable().filterable();
  public static final Field<SalesInvoiceLine, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly().sortable();
  public static final Field<SalesInvoiceLine, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      l -> l.productId, (l, v) -> l.productId = v).filterable();
  public static final Field<SalesInvoiceLine, String> DESCRIPTION = DEF.string("description", "description",
      l -> l.description, (l, v) -> l.description = v).required().maxLength(255);
  public static final Field<SalesInvoiceLine, BigDecimal> QUANTITY = DEF.decimal("quantity", "quantity",
      l -> l.quantity, (l, v) -> l.quantity = v).required().scale(4);
  public static final Field<SalesInvoiceLine, Long> UNIT_OF_MEASURE_ID = DEF.integer("unitOfMeasureId",
      "unit_of_measure_id", l -> l.unitOfMeasureId, (l, v) -> l.unitOfMeasureId = v);
  public static final Field<SalesInvoiceLine, BigDecimal> UNIT_PRICE = DEF.decimal("unitPrice", "unit_price",
      l -> l.unitPrice, (l, v) -> l.unitPrice = v).required().scale(4);
  public static final Field<SalesInvoiceLine, String> TAX_CATEGORY_CODE = DEF.string("taxCategoryCode",
      "tax_category_code", l -> l.taxCategoryCode, (l, v) -> l.taxCategoryCode = v).required().maxLength(50);
  public static final Field<SalesInvoiceLine, BigDecimal> LINE_AMOUNT = DEF.decimal("lineAmount", "line_amount",
      l -> l.lineAmount, (l, v) -> l.lineAmount = v).readOnly();
  public static final Field<SalesInvoiceLine, BigDecimal> TAX_AMOUNT = DEF.decimal("taxAmount", "tax_amount",
      l -> l.taxAmount, (l, v) -> l.taxAmount = v).readOnly();

  public static final Relation<SalesInvoiceLine, SalesInvoice> INVOICE_REL = DEF.manyToOne("invoice",
      () -> SalesInvoice.DEF, "invoice_id");
  public static final Relation<SalesInvoiceLine, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<SalesInvoiceLine, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");

  /** In the invoice's currency: a unit price as given, the amounts rounded; lines in their position. */
  static {
    UNIT_PRICE.money(INVOICE_REL, SalesInvoice.CURRENCY_ID);
    LINE_AMOUNT.money(INVOICE_REL, SalesInvoice.CURRENCY_ID).rounded();
    TAX_AMOUNT.money(INVOICE_REL, SalesInvoice.CURRENCY_ID).rounded();
    DEF.listColumns(LINE_NO, PRODUCT_ID, DESCRIPTION, QUANTITY, UNIT_PRICE, LINE_AMOUNT)
        .defaultSort(SortKey.asc(LINE_NO));
  }

  private Long invoiceId;
  private Long lineNo;
  private Long productId;
  private String description;
  private BigDecimal quantity;
  private Long unitOfMeasureId;
  private BigDecimal unitPrice;
  private String taxCategoryCode;
  private BigDecimal lineAmount;
  private BigDecimal taxAmount;
}
