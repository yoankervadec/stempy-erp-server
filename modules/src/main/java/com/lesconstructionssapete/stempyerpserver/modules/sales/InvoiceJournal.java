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
 * a zero one is left out.
 */
public final class InvoiceJournal {

  /** What the entry is built from. Credits keep their order (revenue first, then taxes). */
  public record Input(LocalDate postingDate, String description, String sourceType, long sourceId, String sourceNo,
      long receivablesAccountId, Map<Long, Money> creditsByAccount, Currency baseCurrency, BigDecimal rate) {
    public Input {
      Objects.requireNonNull(baseCurrency, "baseCurrency");
      if (rate.signum() <= 0) {
        throw new IllegalArgumentException("rate must be above zero");
      }
      creditsByAccount = new LinkedHashMap<>(creditsByAccount);
    }
  }

  /** The entry, and the receivables it debits (the invoice's total in the base currency). */
  public record Output(JournalEntryRequest entry, Money receivables) {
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
        .line(LineRequest.debit(in.receivablesAccountId(), receivables.amount()));
    for (int i = 0; i < accounts.size(); i++) {
      BigDecimal amount = rounded.get(i).amount();
      if (amount.signum() > 0) {
        entry = entry.line(LineRequest.credit(accounts.get(i), amount));
      } else if (amount.signum() < 0) {
        entry = entry.line(LineRequest.debit(accounts.get(i), amount.negate()));
      }
    }
    return new Output(entry, receivables);
  }
}
