package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.EtaSource;

/**
 * When a product short at a site can be there (docs/ARCHITECTURE.md §30.6),
 * for one product, without a database. Before purchasing and transfers
 * exist, from the product site only, in this order:
 * <ol>
 * <li>its expected restock date, when set and not past (MANUAL);</li>
 * <li>its lead time: a purchase arrives the work date plus the lead time
 * (LEAD_TIME); a transfer from site S, the work date plus the trip when S
 * has the quantity, else S's own ETA plus the trip (TRANSFER).</li>
 * </ol>
 * No product site, or no lead time, and no restock date: no ETA.
 */
final class EtaPlanner {

  private EtaPlanner() {
  }

  /** What the ETA reads of the product at one site: its product site. */
  record Rule(Replenishment replenishment, Long fromSiteId, Integer leadTimeDays, LocalDate expectedRestockDate) {
  }

  /** @param fromSiteId the site a TRANSFER comes from; null otherwise */
  record Answer(LocalDate date, EtaSource source, Long fromSiteId) {
  }

  /**
   * @param siteId    the site short of the product
   * @param quantity  what is asked, above zero
   * @param available what each site has available (absent: nothing)
   * @param rules     the product's rule at each site (absent: no product
   *                  site there)
   */
  static Optional<Answer> of(long siteId, BigDecimal quantity, LocalDate workDate, Map<Long, BigDecimal> available,
      Map<Long, Rule> rules) {
    Set<Long> visited = new HashSet<>();
    visited.add(siteId);
    return at(siteId, quantity, workDate, available, rules, visited);
  }

  private static Optional<Answer> at(long siteId, BigDecimal quantity, LocalDate workDate,
      Map<Long, BigDecimal> available, Map<Long, Rule> rules, Set<Long> visited) {
    Rule rule = rules.get(siteId);
    if (rule == null) {
      return Optional.empty();
    }
    LocalDate restock = rule.expectedRestockDate();
    if (restock != null && !restock.isBefore(workDate)) {
      return Optional.of(new Answer(restock, EtaSource.MANUAL, null));
    }
    if (rule.leadTimeDays() == null) {
      return Optional.empty();
    }
    int days = rule.leadTimeDays();
    if (rule.replenishment() != Replenishment.TRANSFER) {
      return Optional.of(new Answer(workDate.plusDays(days), EtaSource.LEAD_TIME, null));
    }
    Long from = rule.fromSiteId();
    // a loop (refused when product sites are saved, so only stored by hand) ends the walk
    if (from == null || !visited.add(from)) {
      return Optional.empty();
    }
    if (available.getOrDefault(from, BigDecimal.ZERO).compareTo(quantity) >= 0) {
      return Optional.of(new Answer(workDate.plusDays(days), EtaSource.TRANSFER, from));
    }
    return at(from, quantity, workDate, available, rules, visited)
        .map(there -> new Answer(there.date().plusDays(days), EtaSource.TRANSFER, from));
  }
}
