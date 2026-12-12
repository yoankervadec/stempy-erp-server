package com.lesconstructionssapete.stempyerpserver.modules.devices;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteInfo;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;

/** The store check of a workstation's and a store account's site (§36.6). */
final class StoreSites {

  private StoreSites() {
  }

  /** NOT_A_STORE when {@code site} is a site that isn't a store; null (no such site) is the reference check's. */
  static void requireStore(Validation v, String field, SiteInfo site) {
    if (site != null && !site.isStore()) {
      v.add(field, "NOT_A_STORE", "is a " + site.kind() + " site, not a store",
          Validation.params("kind", site.kind()));
    }
  }
}
