package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Pure: whether a product's transfers between sites would loop (docs/ARCHITECTURE.md
 * §30.13). A site transferred from another must eventually reach a site that
 * buys, or the ETA (§30.6) would follow the chain forever.
 */
final class ReplenishmentChain {

  private ReplenishmentChain() {
  }

  /**
   * @param sources  the product's stored transfers: site -> the site it is replenished from
   * @param siteId   the site being saved
   * @param fromSiteId the site it would be transferred from
   * @return whether following the chain from {@code fromSiteId}, with this row in place of the
   *         stored one, comes back to {@code siteId}
   */
  static boolean loops(Map<Long, Long> sources, long siteId, long fromSiteId) {
    Map<Long, Long> chain = new HashMap<>(sources);
    chain.put(siteId, fromSiteId);
    Set<Long> seen = new HashSet<>();
    Long current = fromSiteId;
    while (current != null && seen.add(current)) {
      if (current == siteId) {
        return true;
      }
      current = chain.get(current);
    }
    return false; // a site that buys ends the chain; a loop not through siteId was refused when it was made
  }
}
