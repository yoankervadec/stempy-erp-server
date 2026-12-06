package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

class PriceMathTest {

  private static String ending(String price, String ending, PriceRounding direction) {
    return PriceMath.withEnding(new BigDecimal(price), new BigDecimal(ending), direction).toPlainString();
  }

  @Test
  void aPriceGoesToItsEndingInTheDirectionAsked() {
    assertEquals("12.99", ending("12.34", "0.99", PriceRounding.UP));
    assertEquals("11.99", ending("12.34", "0.99", PriceRounding.DOWN));
    assertEquals("11.99", ending("12.34", "0.99", PriceRounding.NEAREST));
    assertEquals("12.99", ending("12.80", "0.99", PriceRounding.NEAREST));
    assertEquals("12.49", ending("12.74", "0.49", PriceRounding.NEAREST));
    assertEquals("13.00", ending("12.01", "0", PriceRounding.UP));
    assertEquals("13.00", ending("12.50", "0", PriceRounding.NEAREST), "a tie goes up");
  }

  @Test
  void aPriceThatAlreadyEndsSoStaysAndNoneGoesBelowZero() {
    assertEquals("12.99", ending("12.9900", "0.99", PriceRounding.UP));
    assertEquals("12.99", ending("12.99", "0.99", PriceRounding.DOWN));
    assertEquals("0.99", ending("0.50", "0.99", PriceRounding.DOWN));
    assertEquals("0.00", ending("0", "0", PriceRounding.DOWN));
  }

  @Test
  void aPercentageIsTakenAtTwoDecimals() {
    assertEquals("7.88", PriceMath.byPercent(new BigDecimal("7.50"), new BigDecimal("5")).toPlainString());
    assertEquals("9.00", PriceMath.byPercent(new BigDecimal("10.0000"), new BigDecimal("-10")).toPlainString());
  }
}
