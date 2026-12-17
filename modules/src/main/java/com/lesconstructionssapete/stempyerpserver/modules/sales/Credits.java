package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.LineTax;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.LineTaxes;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.RateTotal;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxResult;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * Credited lines (docs/ARCHITECTURE.md §28.7) between the repository, the
 * pure CreditPricing and TaxApi's shapes. Pure.
 */
final class Credits {

  private Credits() {
  }

  /**
   * One document's taxes: TaxApi's for the lines it computed (null: none),
   * and the credited lines' shares, by line index. Each rate's total is the
   * sum of its lines', so the lines add up to it exactly; rates in the order
   * they first appear.
   */
  static TaxResult combine(Currency currency, TaxResult computed, SortedMap<Integer, CreditPricing.Priced> credited) {
    Money zero = Money.zero(currency);
    Map<String, RateTotal> rates = new LinkedHashMap<>();
    SortedMap<Integer, LineTaxes> lines = new TreeMap<>();
    Money taxable = zero;
    if (computed != null) {
      taxable = computed.taxableTotal();
      computed.rates().forEach(r -> rates.put(r.rate().code(), r));
      computed.lines().forEach(l -> lines.put(Integer.parseInt(l.key()), l));
    }
    for (Map.Entry<Integer, CreditPricing.Priced> e : credited.entrySet()) {
      Money amount = Money.of(e.getValue().amount(), currency);
      taxable = taxable.plus(amount);
      List<LineTax> taxes = new ArrayList<>();
      for (CreditPricing.Share s : e.getValue().taxes()) {
        LineTax t = new LineTax(s.rate(), Money.of(s.base(), currency), Money.of(s.tax(), currency),
            Money.of(s.recoverable(), currency));
        taxes.add(t);
        rates.merge(s.rate().code(), new RateTotal(s.rate(), t.base(), t.tax(), t.recoverable()),
            (a, b) -> new RateTotal(a.rate(), a.base().plus(b.base()), a.tax().plus(b.tax()),
                a.recoverable().plus(b.recoverable())));
      }
      lines.put(e.getKey(), new LineTaxes(String.valueOf(e.getKey()), amount, taxes));
    }
    Money taxTotal = zero;
    for (RateTotal r : rates.values()) {
      taxTotal = taxTotal.plus(r.tax());
    }
    return new TaxResult(taxable, taxTotal, List.copyOf(rates.values()), List.copyOf(lines.values()));
  }

}
