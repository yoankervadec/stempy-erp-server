package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.PendingPrice;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.PriceRow;

/** Pure arithmetic of price changes (docs/ARCHITECTURE.md §32.4). */
public final class PriceMath {

  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  private PriceMath() {
  }

  /** (new - current) / current, in percent, 2 decimals; null without a current price above zero. */
  public static BigDecimal changePercent(BigDecimal current, BigDecimal next) {
    if (current == null || next == null || current.signum() <= 0) {
      return null;
    }
    return next.subtract(current).multiply(HUNDRED).divide(current, 2, RoundingMode.HALF_UP);
  }

  /** (price - cost) / price, in percent, 2 decimals; null without a cost or a price above zero. */
  public static BigDecimal marginPercent(BigDecimal price, BigDecimal cost) {
    if (price == null || cost == null || price.signum() <= 0) {
      return null;
    }
    return price.subtract(cost).multiply(HUNDRED).divide(price, 2, RoundingMode.HALF_UP);
  }

  /** {@code base} raised (or lowered, below zero) by {@code percent}, at 2 decimals, half up. */
  public static BigDecimal byPercent(BigDecimal base, BigDecimal percent) {
    return base.multiply(HUNDRED.add(percent)).divide(HUNDRED, 2, RoundingMode.HALF_UP);
  }

  /**
   * The price that ends in {@code ending} (0.99 for 12.99, 0 for whole
   * dollars) next to {@code price} in {@code direction}; a price that already
   * ends so stays. NEAREST takes the higher one on a tie. Never below zero:
   * DOWN from under the first such price gives that price.
   *
   * @param ending at least 0 and below 1
   */
  public static BigDecimal withEnding(BigDecimal price, BigDecimal ending, PriceRounding direction) {
    if (ending.signum() < 0 || ending.compareTo(BigDecimal.ONE) >= 0) {
      throw new IllegalArgumentException("ending must be at least 0 and below 1: " + ending);
    }
    BigDecimal below = price.subtract(ending).setScale(0, RoundingMode.FLOOR).add(ending);
    if (below.compareTo(price) == 0) {
      return below.setScale(2, RoundingMode.UNNECESSARY);
    }
    BigDecimal above = below.add(BigDecimal.ONE);
    BigDecimal out = switch (direction) {
      case UP -> above;
      case DOWN -> below;
      case NEAREST -> price.subtract(below).compareTo(above.subtract(price)) < 0 ? below : above;
    };
    if (out.signum() < 0) {
      out = above;
    }
    return out.setScale(2, RoundingMode.UNNECESSARY);
  }

  /**
   * A product's regular price on a day as things stand: the applied price in
   * force, unless an approved change not applied yet takes effect between
   * its start and the day (the latest such change wins), else the product's
   * own current price.
   *
   * @param regular  the applied row in force that day; null when none
   * @param pending  the product's approved changes dated up to the day,
   *                 oldest first
   * @param fallback the product's unitAmount
   */
  public static BigDecimal asThingsStand(PriceRow regular, List<PendingPrice> pending, BigDecimal fallback) {
    BigDecimal price = regular != null ? regular.unitPrice() : fallback;
    for (PendingPrice p : pending) {
      if (regular == null || !p.effectiveDate().isBefore(regular.startsOn())) {
        price = p.newPrice();
      }
    }
    return price;
  }
}
