package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * The arithmetic of discounts (docs/ARCHITECTURE.md §32.5), pure: a line's
 * discount from a percentage or an amount, a document's discount spread over
 * its lines, and the percentages the limits are checked on.
 */
final class SalesDiscounts {

  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  private SalesDiscounts() {
  }

  /**
   * What a discount takes off {@code base}: {@code amount} as given, else
   * {@code percent} of it, rounded; zero with neither (or both: the rules
   * refuse that). Never more than the base when it is positive, nothing off
   * a base that isn't.
   */
  static Money discount(Money base, BigDecimal percent, BigDecimal amount) {
    Money zero = Money.zero(base.currency());
    if (!base.isPositive() || (percent != null && amount != null)) {
      return zero;
    }
    Money off = zero;
    if (amount != null && amount.signum() > 0) {
      off = Money.of(amount, base.currency());
    } else if (percent != null && percent.signum() > 0) {
      off = base.times(percent).times(BigDecimal.ONE.movePointLeft(2)).rounded();
    }
    return off.isGreaterThan(base) ? base : off;
  }

  /**
   * The document's discount spread over the lines in proportion to their
   * amounts (after their own discounts), so they add up to it exactly: the
   * minor units left over by rounding go to the lines with the largest
   * remainders (Money.allocate). Lines at zero or below (and missing ones,
   * null) take nothing. All zero when there is nothing to spread over.
   */
  static List<Money> spread(Money discount, List<Money> amounts) {
    List<BigDecimal> weights = new ArrayList<>();
    BigDecimal total = BigDecimal.ZERO;
    for (Money m : amounts) {
      BigDecimal w = m != null && m.isPositive() ? m.amount() : BigDecimal.ZERO;
      weights.add(w);
      total = total.add(w);
    }
    if (!discount.isPositive() || total.signum() == 0) {
      List<Money> zeros = new ArrayList<>();
      amounts.forEach(m -> zeros.add(Money.zero(discount.currency())));
      return zeros;
    }
    return discount.allocate(weights);
  }

  /** {@code part} in percent of {@code whole}, to 4 decimals (limits compare on it); 0 for a whole of 0 or less. */
  static BigDecimal percent(BigDecimal part, BigDecimal whole) {
    if (whole == null || whole.signum() <= 0 || part == null) {
      return BigDecimal.ZERO.setScale(4);
    }
    return part.multiply(HUNDRED).divide(whole, 4, RoundingMode.HALF_UP);
  }

  /** The base of the document's discount: the sum of the lines' positive amounts. */
  static Money positiveTotal(Money zero, List<Money> amounts) {
    Money total = zero;
    for (Money m : amounts) {
      if (m != null && m.isPositive()) {
        total = total.plus(m);
      }
    }
    return total;
  }
}
