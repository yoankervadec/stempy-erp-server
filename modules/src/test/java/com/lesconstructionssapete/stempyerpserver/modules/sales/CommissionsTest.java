package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.Currency;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.PlanRates;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/** The arithmetic of commissions (§33.11): a line's rate under a plan, its basis, what it earns. */
class CommissionsTest {

  private static final Currency CAD = Currency.getInstance("CAD");

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  @Test
  void aProductsRateWinsOverItsCategorysWhichWinsOverThePlans() {
    PlanRates plan = new PlanRates(1, d("2"), Map.of(10L, d("5")), Map.of(100L, d("8")));
    assertEquals(d("8"), Commissions.rate(plan, 100L, 10L));
    assertEquals(d("5"), Commissions.rate(plan, 101L, 10L));
    assertEquals(d("2"), Commissions.rate(plan, 101L, 11L));
    assertEquals(d("2"), Commissions.rate(plan, null, null)); // free text
    assertEquals(BigDecimal.ZERO, Commissions.rate(null, 100L, 10L)); // no plan
  }

  @Test
  void theBasisIsInTheBaseCurrencyAndNegativeOnACreditNote() {
    assertEquals(Money.of("137.00", "CAD"), Commissions.basis(d("100"), d("1.37"), CAD, false));
    assertEquals(Money.of("-13.71", "CAD"), Commissions.basis(d("10.01"), d("1.37"), CAD, true)); // 13.7137
  }

  @Test
  void aCommissionIsTheRateOfTheBasisRounded() {
    assertEquals(Money.of("0.50", "CAD"), Commissions.commission(Money.of("25", "CAD"), d("2")));
    assertEquals(Money.of("2.47", "CAD"), Commissions.commission(Money.of("33.33", "CAD"), d("7.4")));
    assertEquals(Money.of("-5", "CAD"), Commissions.commission(Money.of("-100", "CAD"), d("5")));
    assertEquals(Money.of("0", "CAD"), Commissions.commission(Money.of("100", "CAD"), BigDecimal.ZERO));
  }
}
