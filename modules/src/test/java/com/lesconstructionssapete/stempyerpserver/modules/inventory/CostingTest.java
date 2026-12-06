package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Random;

import org.junit.jupiter.api.Test;

/** The moving average (docs/ARCHITECTURE.md §30.7), without a database. */
class CostingTest {

  private static final int CAD = 2;

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  private static void assertAmount(String expected, BigDecimal actual) {
    assertEquals(0, d(expected).compareTo(actual), () -> "expected " + expected + ", got " + actual);
  }

  @Test
  void incomingStockMovesTheAverage() {
    Costing.Result first = Costing.incoming(Costing.State.empty(), d("10"), d("40.00"), CAD);
    assertAmount("40.00", first.direct());
    assertAmount("0", first.adjustment());
    assertAmount("4", first.after().averageCost());

    Costing.Result second = Costing.incoming(first.after(), d("10"), d("50.00"), CAD);
    assertAmount("20", second.after().onHand());
    assertAmount("90.00", second.after().value());
    assertAmount("4.5", second.after().averageCost());
  }

  @Test
  void outgoingStockLeavesAtTheAverageAndKeepsIt() {
    Costing.State s = new Costing.State(d("20"), d("90.00"), d("4.500000"));
    Costing.Result r = Costing.outgoing(s, d("4"), null, CAD);
    assertAmount("-18.00", r.direct());
    assertFalse(r.whileNegative());
    assertAmount("16", r.after().onHand());
    assertAmount("72.00", r.after().value());
    assertAmount("4.5", r.after().averageCost());
  }

  @Test
  void emptyingALocationTakesWhatValueIsLeft() {
    Costing.State s = Costing.incoming(Costing.State.empty(), d("3"), d("10.00"), CAD).after();
    Costing.Result one = Costing.outgoing(s, d("1"), null, CAD);
    Costing.Result two = Costing.outgoing(one.after(), d("1"), null, CAD);
    Costing.Result three = Costing.outgoing(two.after(), d("1"), null, CAD);
    assertAmount("-3.33", one.direct());
    assertAmount("-3.33", two.direct());
    assertAmount("-3.34", three.direct());
    assertAmount("0", three.after().value());
    assertAmount("3.333333", three.after().averageCost()); // kept for the next sale below zero
  }

  @Test
  void roundingNeverTakesTheValueBelowZeroWhileStockIsLeft() {
    // 10 at 0.005: each sale of one rounds up to 0.01, which would empty the value after 5 sales
    Costing.State s = Costing.incoming(Costing.State.empty(), d("10"), d("0.05"), CAD).after();
    for (int i = 0; i < 9; i++) {
      s = Costing.outgoing(s, d("1"), null, CAD).after();
      assertTrue(s.value().signum() >= 0, "value " + s.value() + " after sale " + (i + 1));
    }
    assertAmount("0", Costing.outgoing(s, d("1"), null, CAD).after().value());
  }

  @Test
  void goingBelowZeroIsEstimatedAndMarked() {
    Costing.State s = Costing.incoming(Costing.State.empty(), d("2"), d("10.00"), CAD).after();
    Costing.Result r = Costing.outgoing(s, d("5"), s.averageCost(), CAD);
    assertTrue(r.whileNegative());
    assertAmount("-25.00", r.direct()); // the 2 on hand (10.00) and 3 more at 5
    assertAmount("-3", r.after().onHand());
    assertAmount("-15.00", r.after().value());
    assertAmount("5", r.after().averageCost());

    assertThrows(IllegalArgumentException.class, () -> Costing.outgoing(Costing.State.empty(), d("1"), null, CAD));
  }

  @Test
  void stockFillingAHoleClearsItAndAdjustsTheDifference() {
    Costing.State hole = new Costing.State(d("-3"), d("-15.00"), d("5"));
    Costing.Result r = Costing.incoming(hole, d("5"), d("30.00"), CAD);
    assertAmount("30.00", r.direct());
    // the hole was 15.00, the 3 that fill it cost 18.00: 3.00 more cost of goods sold
    assertAmount("-3.00", r.adjustment());
    assertAmount("2", r.after().onHand());
    assertAmount("12.00", r.after().value());
    assertAmount("6", r.after().averageCost());

    // filled exactly: back to zero, at zero
    Costing.Result exact = Costing.incoming(hole, d("3"), d("16.00"), CAD);
    assertAmount("-1.00", exact.adjustment());
    assertAmount("0", exact.after().value());

    // filled in part: still a hole, valued as before
    Costing.Result part = Costing.incoming(hole, d("1"), d("7.00"), CAD);
    assertAmount("-2.00", part.adjustment());
    assertAmount("-2", part.after().onHand());
    assertAmount("-10.00", part.after().value());
  }

  @Test
  void aLocationThatNeverHadStockHasNoAverage() {
    assertNull(Costing.State.empty().averageCost());
    Costing.Result r = Costing.outgoing(Costing.State.empty(), d("2"), d("2.5"), CAD);
    assertAmount("-5.00", r.direct());
    assertAmount("2.5", r.after().averageCost());
  }

  /**
   * Thousands of random movements: after each, the value is the sum of the
   * value entries, a zero quantity is at zero value, and stock on hand is
   * never valued below zero.
   */
  @Test
  void randomMovementsKeepTheBalanceEqualToItsEntries() {
    Random random = new Random(20261205);
    for (int run = 0; run < 50; run++) {
      Costing.State s = Costing.State.empty();
      BigDecimal sum = BigDecimal.ZERO;
      BigDecimal quantity = BigDecimal.ZERO;
      for (int step = 0; step < 400; step++) {
        BigDecimal q = BigDecimal.valueOf(1 + random.nextInt(4000), random.nextInt(3)); // 0.01 to 4000
        Costing.Result r;
        if (random.nextInt(100) < 48) {
          BigDecimal unit = BigDecimal.valueOf(random.nextInt(2_000_000), 4); // 0 to 199.9999
          r = Costing.incoming(s, q, Costing.round(q.multiply(unit), CAD), CAD);
          quantity = quantity.add(q);
        } else {
          BigDecimal estimate = s.averageCost() != null ? s.averageCost() : d("1.234567");
          r = Costing.outgoing(s, q, estimate, CAD);
          quantity = quantity.subtract(q);
        }
        sum = sum.add(r.direct()).add(r.adjustment());
        s = r.after();
        String at = "run " + run + " step " + step;
        assertEquals(0, quantity.compareTo(s.onHand()), at);
        assertEquals(0, sum.compareTo(s.value()), at + ": value " + s.value() + ", entries " + sum);
        if (s.onHand().signum() == 0) {
          assertEquals(0, s.value().signum(), at);
        }
        if (s.onHand().signum() > 0) {
          assertTrue(s.value().signum() >= 0, at + ": " + s.value());
        }
        assertTrue(s.value().scale() <= CAD, at + ": " + s.value());
      }
    }
  }
}
