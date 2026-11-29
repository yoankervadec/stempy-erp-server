package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.LineRequest;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/** The journal entry of a sales invoice (docs/ARCHITECTURE.md §28.5): always balanced, whatever the rate. */
class InvoiceJournalTest {

  private static final Currency CAD = Money.currency("CAD");
  private static final Currency USD = Money.currency("USD");
  private static final long RECEIVABLES = 1, SALES = 2, LABOUR = 3, GST = 4, QST = 5;

  private static InvoiceJournal.Output build(Map<Long, Money> credits, Currency base, String rate) {
    return InvoiceJournal.build(new InvoiceJournal.Input(LocalDate.of(2026, 11, 15), "Invoice INV-000001 - Client",
        "sales.invoice", 7, "INV-000001", RECEIVABLES, credits, base, new BigDecimal(rate), false));
  }

  private static Map<Long, Money> credits(Object... accountAndAmount) {
    Map<Long, Money> out = new LinkedHashMap<>();
    for (int i = 0; i < accountAndAmount.length; i += 2) {
      Money m = (Money) accountAndAmount[i + 1];
      out.put((Long) accountAndAmount[i], m);
    }
    return out;
  }

  /** "accountId:D|C:amount" per line, in order. */
  private static List<String> lines(InvoiceJournal.Output out) {
    List<String> list = new ArrayList<>();
    for (LineRequest l : out.entry().lines()) {
      assertNull(l.accountNo()); // accounts by id, from the setup
      boolean debit = l.debit() != null;
      list.add(l.accountId() + ":" + (debit ? "D" : "C") + ":" + (debit ? l.debit() : l.credit()).toPlainString());
    }
    return list;
  }

  private static void assertBalanced(InvoiceJournal.Output out) {
    BigDecimal debits = BigDecimal.ZERO;
    BigDecimal credits = BigDecimal.ZERO;
    for (LineRequest l : out.entry().lines()) {
      debits = l.debit() == null ? debits : debits.add(l.debit());
      credits = l.credit() == null ? credits : credits.add(l.credit());
      BigDecimal amount = l.debit() == null ? l.credit() : l.debit();
      assertTrue(amount.signum() > 0, "every line has one side above zero");
      assertTrue(amount.stripTrailingZeros().scale() <= 2, "rounded to the cent: " + amount);
    }
    assertEquals(0, debits.compareTo(credits), "debits " + debits + " = credits " + credits);
  }

  @Test
  void aQuebecInvoiceInTheBaseCurrencyPostsItsAmountsAsTheyAre() {
    var out = build(credits(SALES, Money.of("200.00", "CAD"), LABOUR, Money.of("150.00", "CAD"), GST,
        Money.of("17.50", "CAD"), QST, Money.of("34.91", "CAD")), CAD, "1");

    assertEquals(List.of("1:D:402.41", "2:C:200.00", "3:C:150.00", "4:C:17.50", "5:C:34.91"), lines(out));
    assertEquals(Money.of("402.41", "CAD"), out.receivables());
    assertEquals("sales.invoice", out.entry().sourceType());
    assertEquals(7L, out.entry().sourceId());
    assertEquals("INV-000001", out.entry().sourceNo());
  }

  @Test
  void aForeignInvoiceIsConvertedAndStillBalances() {
    // 3 x 33.33 + taxes at 1.3713: each part rounds on its own to 45.71 x 3 + ..., the total does not
    var out = build(credits(SALES, Money.of("33.33", "USD"), LABOUR, Money.of("33.33", "USD"), 9L,
        Money.of("33.33", "USD"), GST, Money.of("5.00", "USD")), CAD, "1.3713");

    // exact: 45.705429 x 3 + 6.8565 = 143.972787 -> 143.97 receivables
    assertEquals(Money.of("143.97", "CAD"), out.receivables());
    assertBalanced(out);
  }

  @Test
  void aNegativeRevenueSumIsADebitAndAZeroOneIsLeftOut() {
    var out = build(credits(SALES, Money.of("100.00", "CAD"), LABOUR, Money.of("-20.00", "CAD"), 9L,
        Money.of("0.00", "CAD"), GST, Money.of("4.00", "CAD")), CAD, "1");

    assertEquals(List.of("1:D:84.00", "2:C:100.00", "3:D:20.00", "4:C:4.00"), lines(out));
  }

  @Test
  void aCreditNotesEntryIsTheMirror() {
    var credits = credits(SALES, Money.of("100.00", "USD"), LABOUR, Money.of("-20.00", "USD"), GST,
        Money.of("4.00", "USD"));
    var invoice = build(credits, CAD, "1.37");
    var note = InvoiceJournal.build(new InvoiceJournal.Input(LocalDate.of(2026, 11, 20), "Credit note CN-000001",
        "sales.credit-note", 8, "CN-000001", RECEIVABLES, credits, CAD, new BigDecimal("1.37"), true));

    assertEquals(List.of("1:D:115.08", "2:C:137.00", "3:D:27.40", "4:C:5.48"), lines(invoice));
    assertEquals(List.of("1:C:115.08", "2:D:137.00", "3:C:27.40", "4:D:5.48"), lines(note));
    assertEquals(invoice.receivables(), note.receivables());
    assertBalanced(note);
  }

  @Test
  void randomInvoicesAtRandomRatesAlwaysBalance() {
    Random random = new Random(20261129);
    for (int n = 0; n < 2_000; n++) {
      Map<Long, Money> credits = new LinkedHashMap<>();
      int accounts = 1 + random.nextInt(6);
      BigDecimal total = BigDecimal.ZERO;
      for (long a = 10; a < 10 + accounts; a++) {
        BigDecimal amount = BigDecimal.valueOf(random.nextInt(2_000_000) - 200_000, 2);
        credits.put(a, Money.of(amount, USD));
        total = total.add(amount);
      }
      if (total.signum() <= 0) {
        continue; // posting refuses those (TOTAL_NOT_POSITIVE)
      }
      BigDecimal rate = BigDecimal.valueOf(1 + random.nextInt(3_000_000), 6); // 0.000001 to 3.000000
      var out = build(credits, CAD, rate.toPlainString());

      assertBalanced(out);
      assertEquals(total.multiply(rate).setScale(2, RoundingMode.HALF_UP), out.receivables().amount(),
          "the receivables are the rounded total x rate");
    }
  }
}
