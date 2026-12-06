package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * The GL side of posted stock movements (docs/ARCHITECTURE.md §30.9), pure:
 * what each account's balance moves by, debits above zero, credits below,
 * merged per account. For one movement:
 * <ul>
 * <li>its cost (what the location's value changed by) is debited to the
 * inventory account and credited to the other side (the opening balance
 * account, the adjustment account, cost of goods sold for a sale);</li>
 * <li>its adjustment (stock filling stock sold below zero at another cost)
 * is debited to the inventory account and credited to cost of goods sold,
 * where those sales were costed.</li>
 * </ul>
 * Signs carry through: stock going out credits inventory.
 */
final class StockJournalEntry {

  private final Map<Long, BigDecimal> net = new LinkedHashMap<>();

  /**
   * @param cogsAccountId needed only when {@code adjustment} isn't zero
   */
  StockJournalEntry add(long inventoryAccountId, long otherAccountId, Long cogsAccountId, BigDecimal cost,
      BigDecimal adjustment) {
    move(inventoryAccountId, cost.add(adjustment));
    move(otherAccountId, cost.negate());
    if (adjustment.signum() != 0) {
      move(Objects.requireNonNull(cogsAccountId, "cogsAccountId"), adjustment.negate());
    }
    return this;
  }

  private void move(long accountId, BigDecimal amount) {
    net.merge(accountId, amount, BigDecimal::add);
  }

  /** Account -> debit (above zero) or credit (below), accounts that net to zero left out. */
  Map<Long, BigDecimal> lines() {
    Map<Long, BigDecimal> out = new LinkedHashMap<>();
    net.forEach((account, amount) -> {
      if (amount.signum() != 0) {
        out.put(account, amount);
      }
    });
    return out;
  }
}
