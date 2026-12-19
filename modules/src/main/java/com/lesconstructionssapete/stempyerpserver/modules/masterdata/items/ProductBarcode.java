package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A barcode of a product (product_barcodes, docs/ARCHITECTURE.md §32.8): what
 * a scanner reads at the register (§33.4) and the shelf labels print (the
 * primary one). ProductBarcodeService adds the rules the fields can't say;
 * PrimaryBarcodeService keeps one primary per product.
 */
public class ProductBarcode extends StandardEntity {

  public static final EntityDefinition<ProductBarcode> DEF = Entities.define(
      "productBarcode", "product_barcodes", ProductBarcode::new);

  public static final Field<ProductBarcode, Long> PRODUCT_ID = DEF.integer(
      "productId", "product_id", ProductBarcode::productId, ProductBarcode::setProductId)
      .required().immutable();

  /** As scanned: a GTIN with a valid check digit, or any printable code of the company's own. */
  public static final Field<ProductBarcode, String> BARCODE = DEF.string(
      "barcode", "barcode", ProductBarcode::barcode, ProductBarcode::setBarcode)
      .required().immutable().maxLength(48);

  /** The key the barcode is found by (Gtin.lookupKey), written on create (ProductBarcodeService). */
  public static final Field<ProductBarcode, String> LOOKUP_KEY = DEF.string(
      "lookupKey", "lookup_key", b -> b.lookupKey, (b, v) -> b.lookupKey = v).internal().immutable();

  /**
   * The unit a scan is in (docs/ARCHITECTURE.md §33.17): the stock unit or a
   * sellable unit of the product (ProductBarcodeService). Null: the product's
   * sales unit.
   */
  public static final Field<ProductBarcode, Long> UNIT_OF_MEASURE_ID = DEF.integer(
      "unitOfMeasureId", "unit_of_measure_id", ProductBarcode::unitOfMeasureId, ProductBarcode::setUnitOfMeasureId);

  /** How many of its unit one scan stands for: 6 for a case of 6 of the unit, 1 for a bundle's own barcode. */
  public static final Field<ProductBarcode, BigDecimal> QUANTITY = DEF.quantity(
      "quantity", "quantity", ProductBarcode::quantity, ProductBarcode::setQuantity)
      .min("0.0001").scale(4);

  /** The one printed on shelf labels; the product's first barcode is primary. */
  public static final Field<ProductBarcode, Boolean> IS_PRIMARY = DEF.bool(
      "isPrimary", "is_primary", ProductBarcode::isPrimary, ProductBarcode::setPrimary);

  /** Filters like "unitOfMeasure.code". */
  public static final Relation<ProductBarcode, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");

  /** Filters and sorts like "product.productNo". */
  public static final Relation<ProductBarcode, Product> PRODUCT_REL = DEF.manyToOne(
      "product", () -> Product.DEF, "product_id");

  public static final Field<ProductBarcode, Boolean> IS_ENABLED = DEF.enabled(
      b -> b.isEnabled, (b, x) -> b.isEnabled = x);

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    QUANTITY.defaultValue(BigDecimal.ONE);
    IS_PRIMARY.defaultValue(false);
    DEF.titleField(BARCODE).listColumns(PRODUCT_ID, BARCODE, UNIT_OF_MEASURE_ID, QUANTITY, IS_PRIMARY, IS_ENABLED)
        .defaultSort(SortKey.asc(PRODUCT_ID), SortKey.asc(BARCODE));
  }

  private Long productId;
  private String barcode;
  private String lookupKey;
  private Long unitOfMeasureId;
  private BigDecimal quantity;
  private boolean isPrimary;
  private Boolean isEnabled;

  public Long productId() {
    return productId;
  }

  public void setProductId(Long productId) {
    this.productId = productId;
  }

  public String barcode() {
    return barcode;
  }

  public void setBarcode(String barcode) {
    this.barcode = barcode;
  }

  public Long unitOfMeasureId() {
    return unitOfMeasureId;
  }

  public void setUnitOfMeasureId(Long unitOfMeasureId) {
    this.unitOfMeasureId = unitOfMeasureId;
  }

  public BigDecimal quantity() {
    return quantity;
  }

  public void setQuantity(BigDecimal quantity) {
    this.quantity = quantity;
  }

  public boolean isPrimary() {
    return isPrimary;
  }

  public void setPrimary(boolean isPrimary) {
    this.isPrimary = isPrimary;
  }
}
