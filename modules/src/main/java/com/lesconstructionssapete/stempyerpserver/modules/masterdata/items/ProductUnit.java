package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A line of a product (product_units, docs/ARCHITECTURE.md §33.17): another
 * unit it is counted in, and its conversion to the stock unit as a ratio,
 * "unitQuantity of this unit = stockQuantity of the stock unit" (16 FBM = 3
 * PC). Never the stock unit, each unit once (ProductRules). Saved with the
 * product, as its "units" collection.
 */
public final class ProductUnit extends StandardEntity {

  public static final EntityDefinition<ProductUnit> DEF = Entities.define("productUnit", "product_units",
      ProductUnit::new);

  public static final Field<ProductUnit, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      u -> u.productId, (u, v) -> u.productId = v).required().immutable();

  /** The unit; changing it would change what every quantity in the row means, so a row is removed instead. */
  public static final Field<ProductUnit, Long> UNIT_OF_MEASURE_ID = DEF.integer("unitOfMeasureId",
      "unit_of_measure_id", u -> u.unitOfMeasureId, (u, v) -> u.unitOfMeasureId = v).required().immutable();

  /** How many of this unit... */
  public static final Field<ProductUnit, BigDecimal> UNIT_QUANTITY = DEF.quantity("unitQuantity", "unit_quantity",
      u -> u.unitQuantity, (u, v) -> u.unitQuantity = v).required().min("0.0001").scale(4);

  /** ...are this many of the stock unit. */
  public static final Field<ProductUnit, BigDecimal> STOCK_QUANTITY = DEF.quantity("stockQuantity",
      "stock_quantity", u -> u.stockQuantity, (u, v) -> u.stockQuantity = v).required().min("0.0001").scale(4);

  /** Offered on sales lines and barcodes. */
  public static final Field<ProductUnit, Boolean> IS_SELLABLE = DEF.bool("isSellable", "is_sellable",
      u -> u.isSellable, (u, v) -> u.isSellable = v);

  /** Offered on purchase lines, once purchasing exists. */
  public static final Field<ProductUnit, Boolean> IS_PURCHASABLE = DEF.bool("isPurchasable", "is_purchasable",
      u -> u.isPurchasable, (u, v) -> u.isPurchasable = v);

  public static final Relation<ProductUnit, Product> PRODUCT_REL = DEF.manyToOne("product", () -> Product.DEF,
      "product_id");

  /** Filters and sorts like "unitOfMeasure.code". */
  public static final Relation<ProductUnit, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne("unitOfMeasure",
      () -> UnitOfMeasure.DEF, "unit_of_measure_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    IS_SELLABLE.defaultValue(true);
    IS_PURCHASABLE.defaultValue(true);
    DEF.listColumns(UNIT_OF_MEASURE_ID, UNIT_QUANTITY, STOCK_QUANTITY, IS_SELLABLE, IS_PURCHASABLE);
  }

  private Long productId;
  private Long unitOfMeasureId;
  private BigDecimal unitQuantity;
  private BigDecimal stockQuantity;
  private Boolean isSellable;
  private Boolean isPurchasable;
}
