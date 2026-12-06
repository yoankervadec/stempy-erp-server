package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.util.Currency;

import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.PlanRates;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * The arithmetic of commissions (docs/ARCHITECTURE.md §33.11), pure: a line's
 * rate under a plan, its basis in the base currency, what it earns.
 */
final class Commissions {

  private static final BigDecimal HUNDREDTH = BigDecimal.ONE.movePointLeft(2);

  private Commissions() {
  }

  /** The product's rate, else its category's, else the plan's default; 0 without a plan. */
  static BigDecimal rate(PlanRates plan, Long productId, Long categoryId) {
    if (plan == null) {
      return BigDecimal.ZERO;
    }
    if (productId != null && plan.byProduct().containsKey(productId)) {
      return plan.byProduct().get(productId);
    }
    if (categoryId != null && plan.byCategory().containsKey(categoryId)) {
      return plan.byCategory().get(categoryId);
    }
    return plan.defaultRate();
  }

  /**
   * A line's amount (after every discount, excluding tax) in the base
   * currency at the document's rate, rounded: negative on a credit note.
   */
  static Money basis(BigDecimal lineAmount, BigDecimal exchangeRate, Currency base, boolean creditNote) {
    Money m = Money.of(lineAmount.multiply(exchangeRate), base).rounded();
    return creditNote ? m.negate() : m;
  }

  /** {@code rate} percent of {@code basis}, rounded; the sign of the basis. */
  static Money commission(Money basis, BigDecimal rate) {
    return basis.times(rate).times(HUNDREDTH).rounded();
  }
}
