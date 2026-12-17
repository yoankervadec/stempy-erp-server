package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.JournalEntryRequest;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.LineRequest;

/**
 * The tenders' entry of a completed cart (docs/ARCHITECTURE.md §33.13), in
 * the base currency, and the store's dimension on the POS's entries. Pure: the
 * accounts are given, the caller checked them.
 *
 * <p>
 * Each tender's account is debited with what the store kept in it (cash: the
 * till, net of the change), receivables credited with the invoice's total.
 * The cash rounding (§33.1) balances it: rounded down, the rounding account
 * is debited; rounded up, credited. A refund (§33.10) is the same entry
 * turned around: the tenders credited, receivables debited with the credit
 * notes' totals.
 */
final class CheckoutJournal {

  static final String SOURCE = "pos.transaction";

  private CheckoutJournal() {
  }

  /**
   * @param documents    what the payment settles, as the description names
   *                     it ("invoice 0003-000042", "credit note CN-000007")
   * @param kept         account -> what the store kept in it, in the order to
   *                     show; zero amounts are left out; below zero: given
   *                     back (a refund), credited
   * @param cashRounding the rounded cash due less the exact one
   * @param receivables  receivables account -> the invoice's total (or below
   *                     zero, the credit notes') in the base currency
   */
  static JournalEntryRequest tenders(LocalDate date, long transactionId, String receiptNo, String documents,
      Map<Long, BigDecimal> kept, BigDecimal cashRounding, Long roundingAccountId, Map<Long, BigDecimal> receivables) {
    boolean refund = receivables.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).signum() < 0;
    JournalEntryRequest entry = JournalEntryRequest.of(date, "POS receipt " + receiptNo + (refund ? " - refund of "
        : " - payment of ") + documents).source(SOURCE, transactionId, receiptNo);
    for (Map.Entry<Long, BigDecimal> e : kept.entrySet()) {
      entry = debit(entry, e.getKey(), e.getValue(), null);
    }
    if (cashRounding.signum() < 0) {
      entry = debit(entry, roundingAccountId, cashRounding.negate(), "cash rounding");
    }
    for (Map.Entry<Long, BigDecimal> e : receivables.entrySet()) {
      entry = debit(entry, e.getKey(), e.getValue().negate(), null);
    }
    if (cashRounding.signum() > 0) {
      entry = debit(entry, roundingAccountId, cashRounding.negate(), "cash rounding");
    }
    return entry;
  }

  /** A debit of {@code amount}: a credit when below zero, nothing when zero. */
  private static JournalEntryRequest debit(JournalEntryRequest entry, long accountId, BigDecimal amount,
      String description) {
    if (amount.signum() == 0) {
      return entry;
    }
    LineRequest line = amount.signum() > 0 ? LineRequest.debit(accountId, amount)
        : LineRequest.credit(accountId, amount.negate());
    return entry.line(description == null ? line : line.description(description));
  }

  /** The entry with the store's dimension (code -> value code) on every line; as it is when there is none. */
  static JournalEntryRequest tagged(JournalEntryRequest entry, Map<String, String> dimensions) {
    if (dimensions.isEmpty()) {
      return entry;
    }
    List<LineRequest> lines = new ArrayList<>();
    for (LineRequest line : entry.lines()) {
      LineRequest tagged = line;
      for (Map.Entry<String, String> d : dimensions.entrySet()) {
        tagged = tagged.dimension(d.getKey(), d.getValue());
      }
      lines.add(tagged);
    }
    return new JournalEntryRequest(entry.postingDate(), entry.description(), entry.sourceType(), entry.sourceId(),
        entry.sourceNo(), lines);
  }
}
