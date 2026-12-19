package com.lesconstructionssapete.stempyerpserver.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * A unit's conversion to a product's stock unit (docs/ARCHITECTURE.md
 * §33.17), as a ratio, pure: "{@code unitQuantity} of the unit =
 * {@code stockQuantity} of the stock unit". A 2x4x8 is "16 FBM = 3 PC", which
 * no decimal factor holds, so the arithmetic keeps both quantities and rounds
 * once, at the end. The stock unit itself is {@link #ONE}.
 *
 * <p>
 * What any document line that counts a product in one of its units uses: a
 * sale, a credit, an inventory journal, later a purchase. The line keeps its
 * own copy of the ratio, so a later change of the product's units never
 * changes it.
 */
public record UnitConversion(BigDecimal unitQuantity, BigDecimal stockQuantity) {

  /** The scale of a quantity in the stock unit (inventory's DECIMAL(19, 4)). */
  public static final int STOCK_SCALE = 4;

  /** The scale of a price converted to another unit: the cent (§33.17). */
  public static final int PRICE_SCALE = 2;

  /** The most decimals a unit may allow (units_of_measure.decimals). */
  public static final int MAX_DECIMALS = 4;

  /** The stock unit's own ratio, 1 = 1. */
  public static final UnitConversion ONE = new UnitConversion(BigDecimal.ONE, BigDecimal.ONE);

  public UnitConversion {
    Objects.requireNonNull(unitQuantity, "unitQuantity");
    Objects.requireNonNull(stockQuantity, "stockQuantity");
    if (unitQuantity.signum() <= 0 || stockQuantity.signum() <= 0) {
      throw new IllegalArgumentException("both quantities of a conversion are above zero: " + unitQuantity + " = "
          + stockQuantity);
    }
  }

  /** The ratio of these two quantities, {@link #ONE} when either is null (a line made before conversions). */
  public static UnitConversion of(BigDecimal unitQuantity, BigDecimal stockQuantity) {
    return unitQuantity == null || stockQuantity == null ? ONE : new UnitConversion(unitQuantity, stockQuantity);
  }

  /** Whether one of this unit is one of the stock unit (the stock unit, or a unit the same size). */
  public boolean isOne() {
    return unitQuantity.compareTo(stockQuantity) == 0;
  }

  /** Whether the two ratios are the same size (2 = 4 is 1 = 2): a price needs no conversion between them. */
  public boolean sameAs(UnitConversion other) {
    return unitQuantity.multiply(other.stockQuantity).compareTo(other.unitQuantity.multiply(stockQuantity)) == 0;
  }

  /**
   * {@code quantity} of this unit in the stock unit, rounded to
   * {@link #STOCK_SCALE} decimals: 3 FBM of "16 FBM = 3 PC" is 0.5625 PC.
   * The same unit gives the quantity back unrounded.
   */
  public BigDecimal toStock(BigDecimal quantity) {
    if (isOne()) {
      return quantity;
    }
    return quantity.multiply(stockQuantity).divide(unitQuantity, STOCK_SCALE, RoundingMode.HALF_UP);
  }

  /**
   * {@code stock} of the stock unit in this unit, rounded to {@code scale}
   * decimals: what a count in pieces is in bundles.
   */
  public BigDecimal fromStock(BigDecimal stock, int scale) {
    if (isOne()) {
      return stock;
    }
    return stock.multiply(unitQuantity).divide(stockQuantity, scale, RoundingMode.HALF_UP);
  }

  /**
   * A price per one of {@code priceUnit} as a price per one of this unit,
   * rounded to the cent once (§33.17): at 0.85 / FBM, a piece of "16 FBM = 3
   * PC" is 0.85 x 16 / 3 = 4.5333, so 4.53. A unit the same size as the price
   * unit keeps the price as it is, unrounded.
   */
  public BigDecimal priceFrom(BigDecimal price, UnitConversion priceUnit) {
    if (sameAs(priceUnit)) {
      return price;
    }
    // price per price unit x (price units in one of this unit)
    // = price x (stockQuantity / unitQuantity) x (priceUnit.unitQuantity / priceUnit.stockQuantity)
    return price.multiply(stockQuantity).multiply(priceUnit.unitQuantity)
        .divide(unitQuantity.multiply(priceUnit.stockQuantity), PRICE_SCALE, RoundingMode.HALF_UP);
  }

  /**
   * A cost per one of the stock unit as a cost per one of this unit, at
   * {@code scale} decimals (a unit cost keeps 6): what the below-cost check
   * compares a line's price with.
   */
  public BigDecimal costFromStock(BigDecimal stockUnitCost, int scale) {
    if (isOne()) {
      return stockUnitCost;
    }
    return stockUnitCost.multiply(stockQuantity).divide(unitQuantity, scale, RoundingMode.HALF_UP);
  }

  /**
   * A cost per one of this unit as a cost per one of the stock unit, at
   * {@code scale} decimals (a unit cost keeps 6): what an inventory journal
   * line's cost, given per its unit, posts at. 400.00 a bundle of "1 BDL =
   * 208 PC" is 1.923077 a piece.
   */
  public BigDecimal costToStock(BigDecimal unitCost, int scale) {
    if (isOne()) {
      return unitCost;
    }
    return unitCost.multiply(unitQuantity).divide(stockQuantity, scale, RoundingMode.HALF_UP);
  }

  /**
   * Whether {@code quantity} has no more than {@code decimals} decimals once
   * its trailing zeros are dropped: 3.50 fits 1, 8.33 doesn't fit 0.
   */
  public static boolean fits(BigDecimal quantity, int decimals) {
    return quantity.stripTrailingZeros().scale() <= decimals;
  }
}
