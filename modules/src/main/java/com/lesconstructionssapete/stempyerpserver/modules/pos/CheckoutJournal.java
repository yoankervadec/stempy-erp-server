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
 * is debited; rounded up, credited.
 */
final class CheckoutJournal {

  static final String SOURCE = "pos.transaction";

  private CheckoutJournal() {
  }

  /**
   * @param kept         account -> what the store kept in it, in the order to
   *                     show; zero amounts are left out
   * @param cashRounding the rounded cash due less the exact one
   * @param receivables  the invoice's total in the base currency
   */
  static JournalEntryRequest tenders(LocalDate date, long transactionId, String receiptNo, String invoiceNo,
      Map<Long, BigDecimal> kept, BigDecimal cashRounding, Long roundingAccountId, long receivablesAccountId,
      BigDecimal receivables) {
    JournalEntryRequest entry = JournalEntryRequest.of(date, "POS receipt " + receiptNo + " - payment of invoice "
        + invoiceNo).source(SOURCE, transactionId, receiptNo);
    for (Map.Entry<Long, BigDecimal> e : kept.entrySet()) {
      if (e.getValue().signum() != 0) {
        entry = entry.line(LineRequest.debit(e.getKey(), e.getValue()));
      }
    }
    if (cashRounding.signum() < 0) {
      entry = entry.line(LineRequest.debit(roundingAccountId, cashRounding.negate()).description("cash rounding"));
    }
    entry = entry.line(LineRequest.credit(receivablesAccountId, receivables));
    if (cashRounding.signum() > 0) {
      entry = entry.line(LineRequest.credit(roundingAccountId, cashRounding).description("cash rounding"));
    }
    return entry;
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
