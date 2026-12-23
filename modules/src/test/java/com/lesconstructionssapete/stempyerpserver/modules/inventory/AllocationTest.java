package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.Allocation.Key;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Allocation.Line;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Allocation.Result;

/** One run of the allocation job at one (product, location) (docs/ARCHITECTURE.md §30.5), without a database. */
class AllocationTest {

  private static final Key A = new Key("sales.order", 1, 11);
  private static final Key B = new Key("sales.order", 2, 21);
  private static final Key C = new Key("sales.order", 3, 31);

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  private static void assertQty(String expected, BigDecimal actual) {
    assertEquals(0, d(expected).compareTo(actual), () -> "expected " + expected + ", got " + actual);
  }

  private static Line line(Key k, String quantity, String held) {
    return new Line(k, quantity == null ? null : d(quantity), d(held));
  }

  @Test
  void theOldestOrderIsServedFirstAndTheRestIsABackorder() {
    Result r = Allocation.allocate(d("10"), List.of(line(A, "6", "0"), line(B, "6", "0"), line(C, "2", "0")),
        Map.of());
    assertQty("6", r.held().get(A));
    assertQty("4", r.held().get(B));
    assertQty("0", r.held().get(C));
    assertEquals(DemandStatus.RESERVED, r.status().get(A));
    assertEquals(DemandStatus.BACKORDERED, r.status().get(B));
    assertEquals(DemandStatus.BACKORDERED, r.status().get(C));
  }

  @Test
  void freeStockOnly_anOlderBackorderNeverTakesFromANewerLine() {
    // B was served while A wanted less; A now wants more than is free
    Result r = Allocation.allocate(d("10"), List.of(line(A, "8", "2"), line(B, "6", "6")), Map.of());
    assertQty("4", r.held().get(A));
    assertQty("6", r.held().get(B));
    assertEquals(DemandStatus.BACKORDERED, r.status().get(A));
  }

  @Test
  void aLineWantingLessGivesTheRestBackAndAGoneLineHoldsNothing() {
    Result r = Allocation.allocate(d("10"), List.of(line(A, "2", "5"), line(B, "8", "3")), Map.of(C, d("2")));
    assertQty("2", r.held().get(A));
    assertQty("0", r.held().get(C));
    // what A and C gave back goes to B in the same run
    assertQty("8", r.held().get(B));
    assertEquals(DemandStatus.RESERVED, r.status().get(B));
  }

  @Test
  void whenStockGoesTheNewestOrdersGiveTheirsUpFirst() {
    Result r = Allocation.allocate(d("5"), List.of(line(A, "4", "4"), line(B, "3", "3"), line(C, "2", "2")),
        Map.of());
    assertQty("4", r.held().get(A));
    assertQty("1", r.held().get(B));
    assertQty("0", r.held().get(C));
    // below zero: nothing on hand
    Result none = Allocation.allocate(d("-2"), List.of(line(A, "4", "4")), Map.of());
    assertQty("0", none.held().get(A));
  }

  @Test
  void aLineBeingChangedKeepsWhatItHoldsAndIsNotDecided() {
    Result r = Allocation.allocate(d("5"), List.of(line(A, null, "4"), line(B, "3", "3")), Map.of());
    assertQty("4", r.held().get(A));
    assertQty("1", r.held().get(B));
    assertEquals(Map.of(B, DemandStatus.BACKORDERED), r.status());
  }

  @Test
  void randomRunsKeepTheRules() {
    Random rnd = new Random(7);
    Key[] keys = {A, B, C, new Key("sales.order", 4, 41), new Key("transfer", 5, 51)};
    for (int run = 0; run < 2000; run++) {
      BigDecimal onHand = BigDecimal.valueOf(rnd.nextInt(30) - 5);
      List<Line> lines = new ArrayList<>();
      BigDecimal held = BigDecimal.ZERO;
      for (Key k : keys) {
        if (rnd.nextInt(4) == 0) {
          continue;
        }
        BigDecimal h = BigDecimal.valueOf(rnd.nextInt(8));
        lines.add(new Line(k, rnd.nextInt(6) == 0 ? null : BigDecimal.valueOf(rnd.nextInt(10) + 1), h));
        held = held.add(h);
      }
      Result r = Allocation.allocate(onHand, lines, Map.of());
      BigDecimal supply = onHand.max(BigDecimal.ZERO);
      BigDecimal untouched = lines.stream().filter(l -> l.quantity() == null).map(Line::held)
          .reduce(BigDecimal.ZERO, BigDecimal::add);
      // never more than on hand, except what lines being changed keep
      assertTrue(r.total().compareTo(supply.max(untouched)) <= 0, "run " + run);
      Map<Key, BigDecimal> before = new HashMap<>();
      lines.forEach(l -> before.put(l.key(), l.held()));
      boolean freeLeft = r.total().compareTo(supply) < 0;
      for (Line l : lines) {
        BigDecimal after = r.held().get(l.key());
        assertTrue(after.signum() >= 0);
        if (l.quantity() == null) {
          assertEquals(0, after.compareTo(l.held()));
          continue;
        }
        assertTrue(after.compareTo(l.quantity()) <= 0, "a line holds more than it wants");
        // free stock left over means every decided line got all it wants
        if (freeLeft) {
          assertEquals(0, after.compareTo(l.quantity()), "free stock left while a line is short");
        }
      }
    }
  }
}
