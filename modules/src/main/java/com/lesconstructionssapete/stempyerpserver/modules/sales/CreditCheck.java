package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.CreditOutcome;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.CreditStanding;

/**
 * Whether a customer may owe {@code amount} more on account
 * (docs/ARCHITECTURE.md §33.15 step 7). Pure. A customer without a credit
 * limit has no account; one with a limit (0 included) may owe up to it,
 * counting what is open on the ledger. An amount of zero or less (a credit)
 * is always allowed: it never raises what is owed.
 */
public final class CreditCheck {

  private CreditCheck() {
  }

  /**
   * @param limit   the customer's credit limit in the base currency; null: no account
   * @param balance what is open on the customer's ledger, signed (owed above zero)
   * @param amount  what would be added to it, in the base currency
   */
  public static CreditStanding check(BigDecimal limit, BigDecimal balance, BigDecimal amount) {
    BigDecimal available = limit == null ? null : limit.subtract(balance);
    CreditOutcome outcome;
    if (amount.signum() <= 0) {
      outcome = CreditOutcome.OK;
    } else if (limit == null) {
      outcome = CreditOutcome.NO_ACCOUNT;
    } else if (balance.add(amount).compareTo(limit) > 0) {
      outcome = CreditOutcome.OVER_LIMIT;
    } else {
      outcome = CreditOutcome.OK;
    }
    return new CreditStanding(outcome, limit, balance, amount, available);
  }
}
