package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.CreditOutcome;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.CreditStanding;

/** CreditCheck (docs/ARCHITECTURE.md §33.15 step 7): accounts, limits, and credits never refused. */
class CreditCheckTest {

  private static CreditStanding check(String limit, String balance, String amount) {
    return CreditCheck.check(limit == null ? null : new BigDecimal(limit), new BigDecimal(balance),
        new BigDecimal(amount));
  }

  @Test
  void withoutALimitThereIsNoAccount() {
    CreditStanding s = check(null, "0", "0.01");
    assertEquals(CreditOutcome.NO_ACCOUNT, s.outcome());
    assertNull(s.available());
  }

  @Test
  void upToTheLimitIsAllowedAndACentMoreIsNot() {
    assertEquals(CreditOutcome.OK, check("500", "270.05", "229.95").outcome());
    CreditStanding over = check("500", "270.05", "229.96");
    assertEquals(CreditOutcome.OVER_LIMIT, over.outcome());
    assertEquals(0, new BigDecimal("229.95").compareTo(over.available()));
    assertEquals(CreditOutcome.OVER_LIMIT, check("0", "0", "0.01").outcome());
  }

  @Test
  void aCreditOrNothingIsAlwaysAllowed() {
    assertEquals(CreditOutcome.OK, check(null, "100", "0").outcome());
    assertEquals(CreditOutcome.OK, check(null, "100", "-50").outcome());
    CreditStanding s = check("100", "250", "-50"); // already over: a credit still goes through
    assertEquals(CreditOutcome.OK, s.outcome());
    assertEquals(0, new BigDecimal("-150").compareTo(s.available()));
  }

  @Test
  void aCreditBalanceAddsToWhatIsAvailable() {
    assertEquals(CreditOutcome.OK, check("100", "-50", "150").outcome());
    assertEquals(CreditOutcome.OVER_LIMIT, check("100", "-50", "150.01").outcome());
  }
}
