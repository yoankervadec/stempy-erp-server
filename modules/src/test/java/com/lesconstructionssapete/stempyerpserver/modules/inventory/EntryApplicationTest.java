package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.EntryApplication.Applied;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.EntryApplication.Open;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.EntryApplication.Result;

/** Entry application (docs/ARCHITECTURE.md §30.4), without a database. */
class EntryApplicationTest {

  private static final LocalDate D1 = LocalDate.of(2026, 12, 1);
  private static final LocalDate D2 = LocalDate.of(2026, 12, 2);
  private static final LocalDate D3 = LocalDate.of(2026, 12, 3);

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  private static void assertQty(String expected, BigDecimal actual) {
    assertEquals(0, d(expected).compareTo(actual), () -> "expected " + expected + ", got " + actual);
  }

  @Test
  void outboundTakesTheOldestFirstByDateThenId() {
    // entry 3 is the oldest by date though written last
    List<Open> open = List.of(new Open(1, D2, d("4")), new Open(2, D3, d("5")), new Open(3, D1, d("2")));
    Result r = EntryApplication.apply(open, d("-7"));
    assertEquals(List.of(3L, 1L, 2L), r.applied().stream().map(Applied::entryId).toList());
    assertQty("2", r.applied().get(0).quantity());
    assertQty("4", r.applied().get(1).quantity());
    assertQty("1", r.applied().get(2).quantity());
    assertQty("0", r.remaining());
    List<Open> after = EntryApplication.after(open, r, 9, D3);
    assertEquals(1, after.size());
    assertEquals(2L, after.get(0).entryId());
    assertQty("4", after.get(0).remaining());
  }

  @Test
  void whatNoEntryCoversStaysOpenBelowZeroAndTheNextInboundFillsIt() {
    List<Open> open = List.of(new Open(1, D1, d("3")));
    Result out = EntryApplication.apply(open, d("-5"));
    assertQty("-2", out.remaining());
    open = EntryApplication.after(open, out, 2, D2);
    assertEquals(List.of(new Open(2, D2, d("-2"))), open);

    Result in = EntryApplication.apply(open, d("10"));
    assertEquals(List.of(new Applied(2, d("2"))), in.applied());
    assertQty("8", in.remaining());
    open = EntryApplication.after(open, in, 3, D3);
    assertEquals(1, open.size());
    assertEquals(3L, open.get(0).entryId());
    assertQty("8", open.get(0).remaining());
  }

  @Test
  void anInboundEntryWithNothingBelowZeroStaysWhole() {
    Result r = EntryApplication.apply(List.of(new Open(1, D1, d("3"))), d("2"));
    assertTrue(r.applied().isEmpty());
    assertQty("2", r.remaining());
  }

  /**
   * Random movements, positive and negative: the open entries are always of
   * one sign and sum to the running on hand, and each entry's quantity is its
   * remaining plus what was applied with it.
   */
  @Test
  void randomMovementsKeepTheOpenEntriesTiedToOnHand() {
    Random random = new Random(20261223);
    for (int run = 0; run < 200; run++) {
      List<Open> open = new ArrayList<>();
      Map<Long, BigDecimal> quantities = new HashMap<>();
      Map<Long, BigDecimal> appliedWith = new HashMap<>();
      BigDecimal onHand = BigDecimal.ZERO;
      for (long id = 1; id <= 60; id++) {
        BigDecimal q = BigDecimal.valueOf(random.nextInt(2000) - 1000, 2);
        if (q.signum() == 0) {
          continue;
        }
        // dates mostly in order, sometimes backdated
        LocalDate date = D1.plusDays(id / 3 - (random.nextInt(5) == 0 ? random.nextInt(10) : 0));
        Result r = EntryApplication.apply(open, q);
        quantities.put(id, q.abs());
        for (Applied a : r.applied()) {
          appliedWith.merge(id, a.quantity(), BigDecimal::add);
          appliedWith.merge(a.entryId(), a.quantity(), BigDecimal::add);
        }
        open = EntryApplication.after(open, r, id, date);
        onHand = onHand.add(q);

        BigDecimal sum = open.stream().map(Open::remaining).reduce(BigDecimal.ZERO, BigDecimal::add);
        assertEquals(0, onHand.compareTo(sum), "run " + run + " entry " + id);
        assertTrue(open.stream().allMatch(o -> o.remaining().signum() > 0)
            || open.stream().allMatch(o -> o.remaining().signum() < 0), "one sign, run " + run);
      }
      Map<Long, BigDecimal> remaining = new HashMap<>();
      open.forEach(o -> remaining.put(o.entryId(), o.remaining().abs()));
      for (Map.Entry<Long, BigDecimal> e : quantities.entrySet()) {
        BigDecimal accounted = remaining.getOrDefault(e.getKey(), BigDecimal.ZERO)
            .add(appliedWith.getOrDefault(e.getKey(), BigDecimal.ZERO));
        assertEquals(0, e.getValue().compareTo(accounted), "entry " + e.getKey() + " of run " + run);
      }
    }
  }
}
