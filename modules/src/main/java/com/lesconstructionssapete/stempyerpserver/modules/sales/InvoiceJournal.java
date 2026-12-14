package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.JournalEntryRequest;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.LineRequest;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * Pure: the journal entry of a sales invoice (docs/ARCHITECTURE.md §28.5),
 * in the company's base currency.
 *
 * <p>
 * Each credit (the revenue of an account, the tax of a kind) is converted
 * exactly ({@code amount x rate}), then all of them are rounded together with
 * {@link Money#roundKeepingTotal}, so they add up to {@code round(total x
 * rate)}: the receivables debit. The entry balances whatever the rate. A
 * negative revenue sum (more discount than sales on an account) is a debit;
 * a zero one is left out. A credit note's entry is the mirror (§28.7):
 * receivables credited, revenue and taxes debited.
 *
 * <p>
 * The stock lines (§30.9: cost of goods sold against inventory) are already
 * in the base currency, signed as they post (a debit above zero, a credit
 * below, a credit note's already mirrored), and are added as they are: they
 * balance among themselves.
 */
public final class InvoiceJournal {

  /**
   * What the entry is built from. Credits keep their order (revenue first,
   * then taxes); {@code mirror}: a credit note's entry, every side swapped
   * (except the stock lines, given as they post).
   *
   * @param stockByAccount base currency, debit above zero, credit below;
   *                       must add up to zero
   */
  public record Input(LocalDate postingDate, String description, String sourceType, long sourceId, String sourceNo,
      long receivablesAccountId, Map<Long, Money> creditsByAccount, Currency baseCurrency, BigDecimal rate,
      boolean mirror, Map<Long, BigDecimal> stockByAccount) {
    public Input {
      Objects.requireNonNull(baseCurrency, "baseCurrency");
      if (rate.signum() <= 0) {
        throw new IllegalArgumentException("rate must be above zero");
      }
      creditsByAccount = new LinkedHashMap<>(creditsByAccount);
      stockByAccount = new LinkedHashMap<>(stockByAccount);
      if (stockByAccount.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).signum() != 0) {
        throw new IllegalArgumentException("the stock lines don't balance: " + stockByAccount);
      }
    }

    /** No stock lines: an invoice of services, or before inventory moved with sales. */
    public Input(LocalDate postingDate, String description, String sourceType, long sourceId, String sourceNo,
        long receivablesAccountId, Map<Long, Money> creditsByAccount, Currency baseCurrency, BigDecimal rate,
        boolean mirror) {
      this(postingDate, description, sourceType, sourceId, sourceNo, receivablesAccountId, creditsByAccount,
          baseCurrency, rate, mirror, Map.of());
    }
  }

  /**
   * The entry, the receivables it debits (credits for a credit note: the
   * total in the base currency), and each credit's rounded base amount by
   * account (an invoice's revenue in the base currency, §23.15 D16).
   */
  public record Output(JournalEntryRequest entry, Money receivables, Map<Long, Money> byAccount) {
  }

  private InvoiceJournal() {
  }

  public static Output build(Input in) {
    List<Long> accounts = new ArrayList<>(in.creditsByAccount().keySet());
    List<Money> exact = new ArrayList<>();
    for (Long account : accounts) {
      exact.add(Money.of(in.creditsByAccount().get(account).amount().multiply(in.rate()), in.baseCurrency()));
    }
    List<Money> rounded = Money.roundKeepingTotal(exact);
    Money receivables = Money.sum(in.baseCurrency(), rounded);

    JournalEntryRequest entry = JournalEntryRequest.of(in.postingDate(), in.description())
        .source(in.sourceType(), in.sourceId(), in.sourceNo())
        .line(side(in.receivablesAccountId(), receivables.amount(), !in.mirror()));
    for (int i = 0; i < accounts.size(); i++) {
      BigDecimal amount = rounded.get(i).amount();
      if (amount.signum() != 0) {
        // a positive part is a credit on an invoice, a debit on a credit note; a negative one the other way
        entry = entry.line(side(accounts.get(i), amount.abs(), (amount.signum() < 0) != in.mirror()));
      }
    }
    for (Map.Entry<Long, BigDecimal> e : in.stockByAccount().entrySet()) {
      if (e.getValue().signum() != 0) {
        entry = entry.line(side(e.getKey(), e.getValue().abs(), e.getValue().signum() > 0));
      }
    }
    Map<Long, Money> byAccount = new LinkedHashMap<>();
    for (int i = 0; i < accounts.size(); i++) {
      byAccount.put(accounts.get(i), rounded.get(i));
    }
    return new Output(entry, receivables, byAccount);
  }

  private static LineRequest side(long account, BigDecimal amount, boolean debit) {
    return debit ? LineRequest.debit(account, amount) : LineRequest.credit(account, amount);
  }
}
