package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.shared.Money;

/** The arithmetic of discounts (§32.5): a line's, the invoice's spread, the percentages limits read. */
class SalesDiscountsTest {

  private static Money cad(String amount) {
    return Money.of(amount, "CAD");
  }

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  @Test
  void aLinesDiscountIsAPercentageOrAnAmountNeverMoreThanTheLine() {
    assertEquals(cad("3.33"), SalesDiscounts.discount(cad("33.30"), d("10"), null));
    assertEquals(cad("0.01"), SalesDiscounts.discount(cad("0.05"), d("15"), null)); // 0.0075 rounds to 0.01
    assertEquals(cad("5.00"), SalesDiscounts.discount(cad("50"), null, d("5")));
    assertEquals(cad("50"), SalesDiscounts.discount(cad("50"), null, d("60")));
    assertEquals(cad("50"), SalesDiscounts.discount(cad("50"), d("100"), null));
    assertEquals(cad("0"), SalesDiscounts.discount(cad("-10"), d("10"), null)); // nothing off a negative line
    assertEquals(cad("0"), SalesDiscounts.discount(cad("50"), d("10"), d("5"))); // both: refused by the rules
    assertEquals(cad("0"), SalesDiscounts.discount(cad("50"), null, null));
  }

  @Test
  void theInvoicesDiscountIsSpreadExactlyOverThePositiveLines() {
    List<Money> parts = SalesDiscounts.spread(cad("10"), Arrays.asList(cad("270"), cad("45")));
    assertEquals(List.of(cad("8.57"), cad("1.43")), parts);

    // three equal lines: the cent left over goes to one of them, the total holds
    parts = SalesDiscounts.spread(cad("1.00"), List.of(cad("10"), cad("10"), cad("10")));
    assertEquals(cad("1.00"), Money.sum(cad("0").currency(), parts));

    // a negative line and an incomplete one take nothing
    List<Money> amounts = new ArrayList<>(Arrays.asList(cad("100"), cad("-20"), null, cad("100")));
    assertEquals(List.of(cad("5"), cad("0"), cad("0"), cad("5")), SalesDiscounts.spread(cad("10"), amounts));

    // nothing to spread over
    assertEquals(List.of(cad("0")), SalesDiscounts.spread(cad("10"), List.of(cad("-5"))));
  }

  @Test
  void percentagesAreKeptToFourDecimals() {
    assertEquals(d("33.3333"), SalesDiscounts.percent(d("1"), d("3")));
    assertEquals(d("10.0000"), SalesDiscounts.percent(d("30"), d("300")));
    assertEquals(d("0.0000"), SalesDiscounts.percent(d("5"), d("0")));
    assertEquals(cad("200"), SalesDiscounts.positiveTotal(cad("0"), Arrays.asList(cad("100"), cad("-50"), null,
        cad("100"))));
  }
}
