package com.lesconstructionssapete.stempyerpserver.shared;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/**
 * The arithmetic of discounts (docs/ARCHITECTURE.md §32.5), pure: a line's
 * discount from a percentage or an amount, a document's discount spread over
 * its lines, and the percentages the limits are checked on.
 */
public final class Discounts {

  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  private Discounts() {
  }

  /**
   * What a discount takes off {@code base}: {@code amount} as given, else
   * {@code percent} of it, rounded; zero with neither (or both: the rules
   * refuse that). Never more than the base when it is positive, nothing off
   * a base that isn't.
   */
  public static Money discount(Money base, BigDecimal percent, BigDecimal amount) {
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
  public static List<Money> spread(Money discount, List<Money> amounts) {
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
  public static BigDecimal percent(BigDecimal part, BigDecimal whole) {
    if (whole == null || whole.signum() <= 0 || part == null) {
      return BigDecimal.ZERO.setScale(4);
    }
    return part.multiply(HUNDRED).divide(whole, 4, RoundingMode.HALF_UP);
  }

  /**
   * A discount as the limits see it (docs/ARCHITECTURE.md §32.7): what came
   * off, what it came off, and its percentage when it was given as one, null
   * when given as an amount. A percentage is compared as given, never worked
   * back from the cents (20 % of 468.74 is 93.75, which is 20.0004 %); an
   * amount may be what the limit's percentage rounds to.
   */
  public record Taken(Money off, Money base, BigDecimal given) {

    /** In percent: as given, else worked out; 0 when nothing came off. */
    public BigDecimal percent() {
      if (!off.isPositive()) {
        return BigDecimal.ZERO.setScale(4);
      }
      return given != null ? given : Discounts.percent(off.amount(), base.amount());
    }

    /** No more than {@code limit} percent. */
    public boolean within(BigDecimal limit) {
      return percent().compareTo(limit) <= 0
          || given == null && !off.isGreaterThan(discount(base, limit, null));
    }

    /**
     * No larger, in percent, than {@code before}. A percentage replacing an
     * amount is a new discount: the amount may stand for a little more than
     * was allowed, by its rounding, and a percentage would carry that over
     * to any quantity.
     */
    public boolean noMoreThan(Taken before) {
      if (!off.isPositive()) {
        return true;
      }
      if (!before.off.isPositive()) {
        return false;
      }
      if (before.given != null) {
        return within(before.given);
      }
      return given == null && percent().compareTo(before.percent()) <= 0;
    }
  }

  /** The base of the document's discount: the sum of the lines' positive amounts. */
  public static Money positiveTotal(Money zero, List<Money> amounts) {
    Money total = zero;
    for (Money m : amounts) {
      if (m != null && m.isPositive()) {
        total = total.plus(m);
      }
    }
    return total;
  }
}
