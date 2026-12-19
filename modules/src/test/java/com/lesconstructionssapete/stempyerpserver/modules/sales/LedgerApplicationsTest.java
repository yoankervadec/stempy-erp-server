package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications.Applied;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications.Ask;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications.Open;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;

/** What applying a ledger entry settles (docs/ARCHITECTURE.md §33.15 step 7), without a database. */
class LedgerApplicationsTest {

  private static final long C = 7;
  private static final LocalDate JAN = LocalDate.of(2026, 1, 31);
  private static final LocalDate FEB = LocalDate.of(2026, 2, 28);
  private static final LocalDate MAR = LocalDate.of(2026, 3, 31);

  private static Open invoice(long id, LocalDate due, String open) {
    return new Open(id, C, LedgerEntryType.INVOICE, due, new BigDecimal(open));
  }

  private static Open payment(long id, String open) {
    return new Open(id, C, LedgerEntryType.PAYMENT, JAN, new BigDecimal(open));
  }

  private static void assertApplied(List<Applied> actual, Object... targetsAndAmounts) {
    assertEquals(targetsAndAmounts.length / 2, actual.size(), actual.toString());
    for (int i = 0; i < actual.size(); i++) {
      assertEquals(((Number) targetsAndAmounts[2 * i]).longValue(), actual.get(i).target(), actual.toString());
      assertEquals(0, new BigDecimal((String) targetsAndAmounts[2 * i + 1]).compareTo(actual.get(i).amount()),
          actual.toString());
    }
  }

  @Test
  void theOldestDueDateIsSettledFirstAndWhatIsLeftStaysOpen() {
    Open pay = payment(1, "-250.00");
    List<Open> candidates = List.of(invoice(4, MAR, "100.00"), invoice(2, JAN, "120.00"), invoice(3, FEB, "80.00"));
    assertApplied(LedgerApplications.oldestFirst(pay, candidates), 2, "120.00", 3, "80.00", 4, "50.00");

    // more than everything open: all settled, the rest left on the payment
    assertApplied(LedgerApplications.oldestFirst(payment(1, "-500"), candidates), 2, "120", 3, "80", 4, "100");

    // the same due date: the older entry first
    assertApplied(LedgerApplications.oldestFirst(payment(1, "-50"),
        List.of(invoice(9, JAN, "40"), invoice(8, JAN, "40"))), 8, "40", 9, "10");
  }

  @Test
  void onlyTheCustomersEntriesOpenTheOtherWayAreSettled() {
    List<Open> candidates = List.of(
        invoice(2, JAN, "0"), // settled already
        payment(3, "-40"), // the same way as the payment
        new Open(4, C + 1, LedgerEntryType.INVOICE, JAN, new BigDecimal("40")), // another customer's
        payment(1, "-10"), // the payment itself, as it was listed
        invoice(5, FEB, "30"));
    assertApplied(LedgerApplications.oldestFirst(payment(1, "-100"), candidates), 5, "30");

    // an invoice applied to open credits: the other way round works the same
    Open inv = invoice(10, FEB, "70");
    assertApplied(LedgerApplications.oldestFirst(inv, List.of(payment(11, "-50"), payment(12, "-50"))),
        11, "50", 12, "20");
    assertTrue(LedgerApplications.oldestFirst(payment(1, "0"), List.of(invoice(2, JAN, "10"))).isEmpty());
  }

  @Test
  void asksAreCheckedAndTakenAsTheyAre() {
    Open pay = payment(1, "-100");
    Map<Long, Open> targets = Map.of(2L, invoice(2, JAN, "60"), 3L, invoice(3, FEB, "60"));
    Validation v = Validation.check();
    // the newer one first, as asked
    assertApplied(LedgerApplications.asked(pay, List.of(new Ask(3L, new BigDecimal("60")),
        new Ask(2L, new BigDecimal("15.5"))), targets, 2, "applications", v), 3, "60", 2, "15.5");
    assertTrue(v.isValid());
    // none asked: none applied
    assertTrue(LedgerApplications.asked(pay, List.of(), targets, 2, "applications", v).isEmpty());
    assertTrue(v.isValid());
  }

  @Test
  void everyWrongAskIsReportedOnItsField() {
    Open pay = payment(1, "-100");
    Map<Long, Open> targets = new HashMap<>();
    targets.put(1L, pay);
    targets.put(2L, invoice(2, JAN, "60"));
    targets.put(3L, payment(3, "-20"));
    targets.put(4L, new Open(4, C + 1, LedgerEntryType.INVOICE, JAN, new BigDecimal("10")));
    targets.put(5L, invoice(5, JAN, "30"));
    List<Ask> asks = List.of(
        new Ask(null, new BigDecimal("1")), // [0] no entry
        new Ask(99L, new BigDecimal("1")), // [1] unknown
        new Ask(4L, new BigDecimal("1")), // [2] another customer's
        new Ask(3L, new BigDecimal("1")), // [3] the same way
        new Ask(1L, new BigDecimal("1")), // [4] itself
        new Ask(2L, new BigDecimal("61")), // [5] more than open
        new Ask(2L, new BigDecimal("1")), // [6] twice
        new Ask(5L, null), // [7] no amount
        new Ask(5L, new BigDecimal("0"))); // [8] twice, and zero
    Validation v = Validation.check();
    assertTrue(LedgerApplications.asked(pay, asks, targets, 2, "applications", v).isEmpty());
    Map<String, String> codes = new HashMap<>();
    for (FieldError e : v.errors()) {
      codes.put(e.field(), e.code());
    }
    assertEquals("REQUIRED", codes.get("applications[0].entryId"));
    assertEquals("INVALID_REFERENCE", codes.get("applications[1].entryId"));
    assertEquals("ENTRY_OTHER_CUSTOMER", codes.get("applications[2].entryId"));
    assertEquals("NOTHING_TO_SETTLE", codes.get("applications[3].entryId"));
    assertEquals("NOTHING_TO_SETTLE", codes.get("applications[4].entryId"));
    assertEquals("OVER_OPEN_AMOUNT", codes.get("applications[5].amount"));
    assertEquals("APPLIED_TWICE", codes.get("applications[6].entryId"));
    assertEquals("REQUIRED", codes.get("applications[7].amount"));
    assertEquals("APPLIED_TWICE", codes.get("applications[8].entryId"));
    assertEquals("TOO_SMALL", codes.get("applications[8].amount"));

    // decimals beyond the currency's, and a total beyond what the payment has open
    Validation w = Validation.check();
    LedgerApplications.asked(pay, List.of(new Ask(2L, new BigDecimal("1.001"))), targets, 2, "applications", w);
    assertEquals("TOO_MANY_DECIMALS", w.errors().get(0).code());
    Validation x = Validation.check();
    LedgerApplications.asked(payment(1, "-50"), List.of(new Ask(2L, new BigDecimal("40")),
        new Ask(5L, new BigDecimal("30"))), targets, 2, "applications", x);
    assertEquals(1, x.errors().size(), x.errors().toString());
    assertEquals("applications", x.errors().get(0).field());
    assertEquals("OVER_AVAILABLE", x.errors().get(0).code());
  }

  /** Settling then undoing gives every open amount back, whatever the split, on 2,000 random ledgers. */
  @Test
  void undoingWhatWasSettledGivesEveryOpenAmountBack() {
    Random random = new Random(42);
    for (int run = 0; run < 2_000; run++) {
      List<Open> invoices = new ArrayList<>();
      BigDecimal owed = BigDecimal.ZERO;
      for (int i = 0; i < 1 + random.nextInt(6); i++) {
        BigDecimal amount = BigDecimal.valueOf(1 + random.nextInt(100_000), 2);
        invoices.add(invoice(10 + i, JAN.plusDays(random.nextInt(90)), amount.toPlainString()));
        owed = owed.add(amount);
      }
      BigDecimal paid = BigDecimal.valueOf(1 + random.nextInt(200_000), 2);
      Open pay = payment(1, paid.negate().toPlainString());
      List<Applied> applied = LedgerApplications.oldestFirst(pay, invoices);

      BigDecimal total = applied.stream().map(Applied::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
      assertEquals(0, total.compareTo(paid.min(owed)), "settles what both have, run " + run);
      Map<Long, BigDecimal> open = new HashMap<>();
      invoices.forEach(i -> open.put(i.id(), i.open()));
      BigDecimal payOpen = pay.open();
      for (Applied a : applied) {
        open.put(a.target(), LedgerApplications.settled(open.get(a.target()), a.amount()));
        payOpen = LedgerApplications.settled(payOpen, a.amount());
        assertTrue(open.get(a.target()).signum() >= 0 && payOpen.signum() <= 0, "never past zero, run " + run);
      }
      assertEquals(0, payOpen.compareTo(paid.subtract(total).negate()), "the rest stays open, run " + run);
      for (Applied a : applied) {
        open.put(a.target(), LedgerApplications.unsettled(open.get(a.target()), BigDecimal.ONE, a.amount()));
        payOpen = LedgerApplications.unsettled(payOpen, BigDecimal.ONE.negate(), a.amount());
      }
      for (Open i : invoices) {
        assertEquals(0, i.open().compareTo(open.get(i.id())), "run " + run);
      }
      assertEquals(0, pay.open().compareTo(payOpen), "run " + run);
    }
  }
}
