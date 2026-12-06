package com.lesconstructionssapete.stempyerpserver.modules.inventory;

/** What a site is (docs/ARCHITECTURE.md §30.3). */
public enum SiteKind {
  /** Sells to customers; a POS store is one. */
  STORE,
  /** Holds stock for the stores and for shipping. */
  WAREHOUSE
}
