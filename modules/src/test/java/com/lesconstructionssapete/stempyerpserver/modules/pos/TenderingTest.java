package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

/** What a cart's payments come to (docs/ARCHITECTURE.md §33.15 step 4d): cash rounding, change, split payments. */
class TenderingTest {

  @Test
  void cashRoundsToTheNearestNickel() {
    assertEquals("10.00", Tendering.roundCash(new BigDecimal("10.02")).toPlainString());
    assertEquals("10.05", Tendering.roundCash(new BigDecimal("10.03")).toPlainString());
    assertEquals("10.05", Tendering.roundCash(new BigDecimal("10.07")).toPlainString());
    assertEquals("10.10", Tendering.roundCash(new BigDecimal("10.08")).toPlainString());
    assertEquals("0.00", Tendering.roundCash(new BigDecimal("0.02")).toPlainString());
    assertTrue(Tendering.isWholeNickels(new BigDecimal("20.05")));
    assertFalse(Tendering.isWholeNickels(new BigDecimal("20.02")));
  }

  @Test
  void cashPaysTheRoundedTotalAndGetsChange() {
    // 97.73 rounds to 97.75 in cash: 100.00 handed over, 2.25 back, 0.02 rounded up
    var s = Tendering.of(new BigDecimal("97.73"), List.of(cash("100.00")));
    assertTrue(s.settled());
    assertEquals("2.25", s.change().toPlainString());
    assertEquals("0.02", s.cashRounding().toPlainString());
    assertEquals("97.75", s.kept().toPlainString());
    assertEquals("0.00", s.balance().toPlainString());

    // rounded down: 10.02 is 10.00 in cash
    s = Tendering.of(new BigDecimal("10.02"), List.of(cash("10.00")));
    assertTrue(s.settled());
    assertEquals("0.00", s.change().toPlainString());
    assertEquals("-0.02", s.cashRounding().toPlainString());
  }

  @Test
  void shortCashIsTakenAsItIsAndACardPaysTheExactRest() {
    var s = Tendering.of(new BigDecimal("10.02"), List.of(cash("5.00")));
    assertFalse(s.settled());
    assertEquals("5.02", s.balance().toPlainString());
    assertEquals("5.00", s.cashDue().toPlainString());
    s = Tendering.of(new BigDecimal("10.02"), List.of(cash("5.00"), card("5.02")));
    assertTrue(s.settled());
    assertEquals("0.00", s.cashRounding().toPlainString());
    assertEquals("10.02", s.kept().toPlainString());
  }

  @Test
  void cardsPayExactlyAndCashRoundsWhatTheyLeave() {
    var s = Tendering.of(new BigDecimal("50.00"), List.of(card("50.00")));
    assertTrue(s.settled());
    assertEquals("0.00", s.change().toPlainString());
    // a card for part, cash for the rest: the rest rounds
    s = Tendering.of(new BigDecimal("50.03"), List.of(card("20.00"), cash("30.05")));
    assertTrue(s.settled());
    assertEquals("0.02", s.cashRounding().toPlainString());
    assertEquals("0.00", s.change().toPlainString());
    // what is left rounds to nothing in cash: a cash payment of 0 settles it
    s = Tendering.of(new BigDecimal("50.02"), List.of(card("50.00")));
    assertFalse(s.settled());
    assertEquals("0.02", s.balance().toPlainString());
    assertEquals("0.00", s.cashDue().toPlainString());
    s = Tendering.of(new BigDecimal("50.02"), List.of(card("50.00"), cash("0.00")));
    assertTrue(s.settled());
    assertEquals("-0.02", s.cashRounding().toPlainString());
  }

  private static Tendering.Paid cash(String amount) {
    return new Tendering.Paid(true, new BigDecimal(amount));
  }

  private static Tendering.Paid card(String amount) {
    return new Tendering.Paid(false, new BigDecimal(amount));
  }
}
