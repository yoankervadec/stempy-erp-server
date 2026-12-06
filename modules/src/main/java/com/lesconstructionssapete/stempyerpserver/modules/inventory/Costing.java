package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * The moving average of one (product, location), docs/ARCHITECTURE.md §30.7.
 * Pure: what one movement costs and what the balance becomes. The caller
 * resolves which unit cost applies; this class only does the arithmetic, so
 * that two rules always hold after every movement:
 * <ul>
 * <li>the balance's value is the sum of the value entries (each result's
 * {@code direct + adjustment} is exactly what the value changed by);</li>
 * <li>a balance at zero quantity is at zero value.</li>
 * </ul>
 *
 * Stock below zero is valued at the cost it was sold at (its "hole" has a
 * value too, negative). Stock that comes in to fill it clears that value
 * exactly; the difference between what the hole was valued at and what the
 * incoming stock cost is the ADJUSTMENT amount, which goes to cost of goods
 * sold (§30.9) instead of skewing the average.
 */
final class Costing {

  /** Decimals of the average cost, as balances.average_cost and products.unit_cost. */
  static final int COST_SCALE = 6;

  private Costing() {
  }

  /**
   * A balance: quantity, value (rounded amounts) and average cost.
   *
   * @param averageCost null: the location never had this product
   */
  record State(BigDecimal onHand, BigDecimal value, BigDecimal averageCost) {

    State {
      Objects.requireNonNull(onHand, "onHand");
      Objects.requireNonNull(value, "value");
    }

    static State empty() {
      return new State(BigDecimal.ZERO, BigDecimal.ZERO, null);
    }
  }

  /**
   * @param direct        the movement's own cost, signed (what a DIRECT value entry holds)
   * @param adjustment    signed, zero unless incoming stock filled stock sold below zero
   * @param whileNegative the movement took stock below zero, part of it at an estimate
   */
  record Result(BigDecimal direct, BigDecimal adjustment, boolean whileNegative, State after) {
  }

  /**
   * Stock coming in at {@code cost} (rounded, at least zero) for
   * {@code quantity} (above zero).
   */
  static Result incoming(State s, BigDecimal quantity, BigDecimal cost, int digits) {
    requirePositive(quantity);
    BigDecimal onHand = s.onHand().add(quantity);
    if (s.onHand().signum() >= 0) {
      BigDecimal value = s.value().add(cost);
      return new Result(cost, BigDecimal.ZERO, false, new State(onHand, value, average(value, onHand, s)));
    }
    // Filling a hole: the part that fills it clears the hole's value, the rest comes in at its own cost.
    BigDecimal hole = s.onHand().negate();
    BigDecimal filled = quantity.min(hole);
    BigDecimal cleared = filled.compareTo(hole) == 0
        ? s.value().negate()
        : round(filled.multiply(s.value()).divide(s.onHand(), 12, Money.ROUNDING), digits);
    BigDecimal rest = quantity.subtract(filled);
    BigDecimal restCost = rest.signum() == 0 ? BigDecimal.ZERO
        : round(rest.multiply(cost).divide(quantity, 12, Money.ROUNDING), digits);
    BigDecimal change = cleared.add(restCost);
    BigDecimal value = onHand.signum() == 0 ? BigDecimal.ZERO : s.value().add(change);
    return new Result(cost, change.subtract(cost), false, new State(onHand, value, average(value, onHand, s)));
  }

  /**
   * Stock going out, {@code quantity} above zero. While stock is on hand it
   * goes out at the average; emptying the location exactly takes what value
   * is left. Beyond what is on hand it goes out at {@code estimate} (the
   * average, or the product's fallback cost at a location that never had
   * stock), which may be null only when the stock on hand covers it.
   *
   * @throws IllegalArgumentException when an estimate is needed and is null
   */
  static Result outgoing(State s, BigDecimal quantity, BigDecimal estimate, int digits) {
    requirePositive(quantity);
    BigDecimal onHand = s.onHand().subtract(quantity);
    if (s.onHand().compareTo(quantity) >= 0) {
      // Never more than what is left: rounding each sale up must not take the value below zero.
      BigDecimal cost = onHand.signum() == 0 ? s.value()
          : round(quantity.multiply(s.averageCost()), digits).min(s.value().max(BigDecimal.ZERO));
      BigDecimal value = onHand.signum() == 0 ? BigDecimal.ZERO : s.value().subtract(cost);
      return new Result(cost.negate(), BigDecimal.ZERO, false, new State(onHand, value, s.averageCost()));
    }
    if (estimate == null) {
      throw new IllegalArgumentException("Going below zero needs an estimated unit cost");
    }
    BigDecimal fromStock = s.onHand().max(BigDecimal.ZERO);
    BigDecimal beyond = quantity.subtract(fromStock);
    BigDecimal cost = (fromStock.signum() > 0 ? s.value() : BigDecimal.ZERO)
        .add(round(beyond.multiply(estimate), digits));
    BigDecimal value = s.value().subtract(cost);
    return new Result(cost.negate(), BigDecimal.ZERO, true, new State(onHand, value, average(value, onHand, s)));
  }

  /** value / onHand at 6 decimals; at zero quantity the last average is kept. */
  private static BigDecimal average(BigDecimal value, BigDecimal onHand, State before) {
    return onHand.signum() == 0 ? before.averageCost() : value.divide(onHand, COST_SCALE, Money.ROUNDING);
  }

  /** An amount in the base currency: rounded to its minor unit. */
  static BigDecimal round(BigDecimal amount, int digits) {
    return amount.setScale(digits, Money.ROUNDING);
  }

  private static void requirePositive(BigDecimal quantity) {
    if (quantity.signum() <= 0) {
      throw new IllegalArgumentException("quantity must be above zero: " + quantity);
    }
  }
}
