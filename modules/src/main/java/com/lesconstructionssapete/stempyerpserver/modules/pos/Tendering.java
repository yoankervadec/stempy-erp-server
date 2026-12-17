package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * What a cart's payments come to (docs/ARCHITECTURE.md §33.1, §33.5, §33.15
 * step 4d). Pure, worked out again from the approved payments on every
 * request, so a voided payment leaves nothing behind. Amounts in the base
 * currency, 2 decimals.
 *
 * <ul>
 * <li>Non-cash tenders pay exactly, never more than what is left.</li>
 * <li>Cash covers what the other tenders leave, rounded to $0.05 (Canada has
 * no pennies): when the cash handed over reaches that rounded amount, the
 * cart is paid, the change is the rest, and the cash rounding is the rounded
 * amount less the exact one (below zero when rounded down). Cash that falls
 * short is taken as it is, unrounded: a card may pay the exact rest.</li>
 * <li>A cart below zero (a return, §33.10) is refunded the same way, signs
 * turned: refunds are payments below zero, cash refunded rounded to $0.05,
 * and every figure of its State is below zero or zero.</li>
 * </ul>
 */
final class Tendering {

  static final BigDecimal NICKEL = new BigDecimal("0.05");

  private Tendering() {
  }

  /** An approved payment: cash or not, and what was handed over. */
  record Paid(boolean cash, BigDecimal amount) {
  }

  /**
   * @param paid         every approved payment, cash at what was handed over
   * @param balance      what is left to pay exactly (0 once paid)
   * @param cashDue      what is left to pay in cash, rounded (0 once paid)
   * @param change       the cash to hand back (0 until paid)
   * @param cashRounding the rounded cash due less the exact one (0 until
   *                     paid in cash)
   * @param kept         what the store keeps: the payments less the change
   */
  record State(BigDecimal total, BigDecimal paid, BigDecimal balance, BigDecimal cashDue, BigDecimal change,
      BigDecimal cashRounding, BigDecimal kept, boolean settled) {
  }

  /** To the nearest $0.05, halves up: 10.02 -> 10.00, 10.03 -> 10.05, 10.08 -> 10.10. */
  static BigDecimal roundCash(BigDecimal amount) {
    return amount.divide(NICKEL, 0, RoundingMode.HALF_UP).multiply(NICKEL).setScale(2, RoundingMode.UNNECESSARY);
  }

  /** Whether an amount is whole nickels, as cash handed over is. */
  static boolean isWholeNickels(BigDecimal amount) {
    return amount.remainder(NICKEL).signum() == 0;
  }

  static State of(BigDecimal total, List<Paid> payments) {
    if (total.signum() >= 0) {
      return paying(total, payments);
    }
    State s = paying(total.negate(), payments.stream().map(p -> new Paid(p.cash(), p.amount().negate())).toList());
    return new State(s.total().negate(), s.paid().negate(), s.balance().negate(), s.cashDue().negate(),
        s.change().negate(), s.cashRounding().negate(), s.kept().negate(), s.settled());
  }

  private static State paying(BigDecimal total, List<Paid> payments) {
    BigDecimal t = money(total);
    BigDecimal nonCash = zero(), cash = zero();
    boolean anyCash = false;
    for (Paid p : payments) {
      if (p.cash()) {
        cash = cash.add(p.amount());
        anyCash = true;
      } else {
        nonCash = nonCash.add(p.amount());
      }
    }
    cash = money(cash);
    nonCash = money(nonCash);
    BigDecimal paid = cash.add(nonCash);
    BigDecimal forCash = t.subtract(nonCash); // what cash has to cover exactly
    BigDecimal cashDue = roundCash(forCash.max(zero()));
    if (anyCash && cash.compareTo(cashDue) >= 0) {
      BigDecimal change = cash.subtract(cashDue);
      BigDecimal rounding = cashDue.subtract(forCash);
      return new State(t, paid, zero(), zero(), change, rounding, paid.subtract(change), true);
    }
    if (!anyCash && nonCash.compareTo(t) >= 0) {
      return new State(t, paid, zero(), zero(), zero(), zero(), paid, true);
    }
    BigDecimal balance = forCash.subtract(cash).max(zero());
    BigDecimal leftInCash = cashDue.subtract(cash).max(zero());
    return new State(t, paid, balance, leftInCash, zero(), zero(), paid, false);
  }

  private static BigDecimal zero() {
    return BigDecimal.ZERO.setScale(2);
  }

  private static BigDecimal money(BigDecimal amount) {
    return amount.setScale(2, RoundingMode.HALF_UP);
  }
}
