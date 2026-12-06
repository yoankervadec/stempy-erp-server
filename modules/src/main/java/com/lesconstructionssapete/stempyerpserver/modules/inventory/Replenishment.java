package com.lesconstructionssapete.stempyerpserver.modules.inventory;

/** How a product is replenished at a site (docs/ARCHITECTURE.md §30.13). */
public enum Replenishment {
  /** Bought from a vendor; the lead time is the vendor's. */
  PURCHASE,
  /** Brought from another site (replenishedFromSiteId); the lead time is the trip's. */
  TRANSFER
}
