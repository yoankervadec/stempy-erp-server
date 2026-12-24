package com.lesconstructionssapete.stempyerpserver.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/** The arithmetic of discounts (§32.5): a line's, the invoice's spread, the percentages limits read. */
class DiscountsTest {

  private static Money cad(String amount) {
    return Money.of(amount, "CAD");
  }

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  @Test
  void aLinesDiscountIsAPercentageOrAnAmountNeverMoreThanTheLine() {
    assertEquals(cad("3.33"), Discounts.discount(cad("33.30"), d("10"), null));
    assertEquals(cad("0.01"), Discounts.discount(cad("0.05"), d("15"), null)); // 0.0075 rounds to 0.01
    assertEquals(cad("5.00"), Discounts.discount(cad("50"), null, d("5")));
    assertEquals(cad("50"), Discounts.discount(cad("50"), null, d("60")));
    assertEquals(cad("50"), Discounts.discount(cad("50"), d("100"), null));
    assertEquals(cad("0"), Discounts.discount(cad("-10"), d("10"), null)); // nothing off a negative line
    assertEquals(cad("0"), Discounts.discount(cad("50"), d("10"), d("5"))); // both: refused by the rules
    assertEquals(cad("0"), Discounts.discount(cad("50"), null, null));
  }

  @Test
  void aPercentageIsLimitedAsGivenAndAnAmountUpToItsRounding() {
    // 20 % of 468.74 is 93.75, 20.0004 % of it; of 481.73, 96.35, 20.0008 %
    Discounts.Taken twenty = new Discounts.Taken(cad("93.75"), cad("468.74"), d("20.000000"));
    Discounts.Taken more = new Discounts.Taken(cad("96.35"), cad("481.73"), d("20.000000"));
    assertTrue(twenty.within(d("20")));
    assertTrue(more.noMoreThan(twenty));
    assertFalse(new Discounts.Taken(cad("98.75"), cad("481.73"), d("20.5")).noMoreThan(twenty));
    // the rounding doesn't let a larger percentage through on a cheap line
    assertFalse(new Discounts.Taken(cad("0.02"), cad("0.15"), d("13")).within(d("10")));

    // an amount: what the percentage rounds to, not a cent more
    Discounts.Taken amount = new Discounts.Taken(cad("93.75"), cad("468.74"), null);
    assertTrue(amount.within(d("20")));
    assertFalse(new Discounts.Taken(cad("93.76"), cad("468.74"), null).within(d("20")));
    assertTrue(amount.noMoreThan(twenty));
    assertTrue(new Discounts.Taken(cad("93.75"), cad("481.73"), null).noMoreThan(amount));
    assertFalse(new Discounts.Taken(cad("93.75"), cad("400"), null).noMoreThan(amount));
    // a percentage in place of an amount is a new discount
    assertFalse(twenty.noMoreThan(amount));

    // nothing off asks nothing, and is no approval of what comes later
    Discounts.Taken none = new Discounts.Taken(cad("0"), cad("0"), d("20"));
    assertEquals(0, none.percent().signum());
    assertTrue(none.noMoreThan(twenty));
    assertFalse(twenty.noMoreThan(none));
  }

  @Test
  void theInvoicesDiscountIsSpreadExactlyOverThePositiveLines() {
    List<Money> parts = Discounts.spread(cad("10"), Arrays.asList(cad("270"), cad("45")));
    assertEquals(List.of(cad("8.57"), cad("1.43")), parts);

    // three equal lines: the cent left over goes to one of them, the total holds
    parts = Discounts.spread(cad("1.00"), List.of(cad("10"), cad("10"), cad("10")));
    assertEquals(cad("1.00"), Money.sum(cad("0").currency(), parts));

    // a negative line and an incomplete one take nothing
    List<Money> amounts = new ArrayList<>(Arrays.asList(cad("100"), cad("-20"), null, cad("100")));
    assertEquals(List.of(cad("5"), cad("0"), cad("0"), cad("5")), Discounts.spread(cad("10"), amounts));

    // nothing to spread over
    assertEquals(List.of(cad("0")), Discounts.spread(cad("10"), List.of(cad("-5"))));
  }

  @Test
  void percentagesAreKeptToFourDecimals() {
    assertEquals(d("33.3333"), Discounts.percent(d("1"), d("3")));
    assertEquals(d("10.0000"), Discounts.percent(d("30"), d("300")));
    assertEquals(d("0.0000"), Discounts.percent(d("5"), d("0")));
    assertEquals(cad("200"), Discounts.positiveTotal(cad("0"), Arrays.asList(cad("100"), cad("-50"), null,
        cad("100"))));
  }
}
