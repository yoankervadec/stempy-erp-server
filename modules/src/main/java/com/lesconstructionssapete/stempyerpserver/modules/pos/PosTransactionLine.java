package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A line of a POS transaction (docs/ARCHITECTURE.md §33.4): a product, by
 * barcode or search, and its quantity. Everything else is the server's: the
 * description, unit and tax category from the product, the price from
 * PricingApi on the business date, the amounts. The unit and its conversion
 * to the product's stock unit are the ones in force when the line was made
 * (§33.17): the stock unit, 1 = 1, until units with conversions (step 6).
 */
public final class PosTransactionLine extends StandardEntity {

  public static final EntityDefinition<PosTransactionLine> DEF = Entities.define("posTransactionLine",
      "pos_transaction_lines", PosTransactionLine::new);

  public static final Field<PosTransactionLine, Long> TRANSACTION_ID = DEF.integer("transactionId",
      "transaction_id", l -> l.transactionId, (l, v) -> l.transactionId = v).required().immutable();
  public static final Field<PosTransactionLine, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly();
  public static final Field<PosTransactionLine, LineKind> LINE_KIND = DEF.enumeration("lineKind", "line_kind",
      LineKind.class, l -> l.lineKind, (l, v) -> l.lineKind = v).readOnly();
  public static final Field<PosTransactionLine, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      l -> l.productId, (l, v) -> l.productId = v).required().immutable();
  /** The barcode scanned, as stored; none when the product was searched or typed. */
  public static final Field<PosTransactionLine, String> BARCODE = DEF.string("barcode", "barcode",
      l -> l.barcode, (l, v) -> l.barcode = v).immutable().maxLength(48);
  public static final Field<PosTransactionLine, String> DESCRIPTION = DEF.string("description", "description",
      l -> l.description, (l, v) -> l.description = v).readOnly();
  public static final Field<PosTransactionLine, BigDecimal> QUANTITY = DEF.quantity("quantity", "quantity",
      l -> l.quantity, (l, v) -> l.quantity = v).required();
  public static final Field<PosTransactionLine, Long> UNIT_OF_MEASURE_ID = DEF.integer("unitOfMeasureId",
      "unit_of_measure_id", l -> l.unitOfMeasureId, (l, v) -> l.unitOfMeasureId = v).readOnly();
  /** unitQuantity of the line's unit = stockQuantity of the product's stock unit (§33.17). */
  public static final Field<PosTransactionLine, BigDecimal> UNIT_QUANTITY = DEF.quantity("unitQuantity",
      "unit_quantity", l -> l.unitQuantity, (l, v) -> l.unitQuantity = v).readOnly();
  public static final Field<PosTransactionLine, BigDecimal> STOCK_QUANTITY = DEF.quantity("stockQuantity",
      "stock_quantity", l -> l.stockQuantity, (l, v) -> l.stockQuantity = v).readOnly();
  /** The product's price on the business date, in its price unit (the stock unit until step 6). */
  public static final Field<PosTransactionLine, BigDecimal> PRICE_UNIT_PRICE = DEF.unitPrice("priceUnitPrice",
      "price_unit_price", l -> l.priceUnitPrice, (l, v) -> l.priceUnitPrice = v).readOnly();
  /** That price in the line's unit, to the cent: what the line charges until discounts (step 4f). */
  public static final Field<PosTransactionLine, BigDecimal> LIST_PRICE = DEF.unitPrice("listPrice", "list_price",
      l -> l.listPrice, (l, v) -> l.listPrice = v).readOnly();
  public static final Field<PosTransactionLine, BigDecimal> UNIT_PRICE = DEF.unitPrice("unitPrice", "unit_price",
      l -> l.unitPrice, (l, v) -> l.unitPrice = v).readOnly();
  public static final Field<PosTransactionLine, String> TAX_CATEGORY_CODE = DEF.string("taxCategoryCode",
      "tax_category_code", l -> l.taxCategoryCode, (l, v) -> l.taxCategoryCode = v).readOnly();
  public static final Field<PosTransactionLine, BigDecimal> LINE_AMOUNT = DEF.amount("lineAmount", "line_amount",
      l -> l.lineAmount, (l, v) -> l.lineAmount = v).readOnly();
  public static final Field<PosTransactionLine, BigDecimal> TAX_AMOUNT = DEF.amount("taxAmount", "tax_amount",
      l -> l.taxAmount, (l, v) -> l.taxAmount = v).readOnly();
  /** Who this line is allocated to (§33.11); none: the transaction's. */
  public static final Field<PosTransactionLine, Long> SALES_STAFF_ID = DEF.integer("salesStaffId",
      "sales_staff_id", l -> l.salesStaffId, (l, v) -> l.salesStaffId = v);

  public static final Relation<PosTransactionLine, PosTransaction> TRANSACTION_REL = DEF.manyToOne("transaction",
      () -> PosTransaction.DEF, "transaction_id");
  public static final Relation<PosTransactionLine, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<PosTransactionLine, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");
  public static final Relation<PosTransactionLine, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");

  static {
    LINE_KIND.defaultValue(LineKind.SALE);
    for (Field<PosTransactionLine, BigDecimal> f : List.of(PRICE_UNIT_PRICE, LIST_PRICE, UNIT_PRICE)) {
      f.money(TRANSACTION_REL, PosTransaction.CURRENCY_ID);
    }
    for (Field<PosTransactionLine, BigDecimal> f : List.of(LINE_AMOUNT, TAX_AMOUNT)) {
      f.money(TRANSACTION_REL, PosTransaction.CURRENCY_ID).rounded();
      f.defaultValue(BigDecimal.ZERO);
    }
    DEF.listColumns(LINE_NO, PRODUCT_ID, DESCRIPTION, QUANTITY, UNIT_PRICE, LINE_AMOUNT)
        .defaultSort(SortKey.asc(LINE_NO));
  }

  private Long transactionId;
  private Long lineNo;
  private LineKind lineKind;
  private Long productId;
  private String barcode;
  private String description;
  private BigDecimal quantity;
  private Long unitOfMeasureId;
  private BigDecimal unitQuantity;
  private BigDecimal stockQuantity;
  private BigDecimal priceUnitPrice;
  private BigDecimal listPrice;
  private BigDecimal unitPrice;
  private String taxCategoryCode;
  private BigDecimal lineAmount;
  private BigDecimal taxAmount;
  private Long salesStaffId;
}
