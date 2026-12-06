package com.lesconstructionssapete.stempyerpserver.modules.inventory;

/**
 * What a location of a site is for (docs/ARCHITECTURE.md §30.3). STOCK and
 * DISPLAY may count in the site's availability; DEFECTIVE and RECEIVING never
 * do.
 */
public enum LocationPurpose {
  /** The stock room, the shelves. Sellable by default. */
  STOCK,
  /** Floor models. Sellable by default. */
  DISPLAY,
  /** Returned or damaged, waiting for the vendor or a write-down. Never sellable; blocks negative stock by default. */
  DEFECTIVE,
  /** Received, not yet put away. Never sellable. */
  RECEIVING;

  /** Whether a location of this purpose may count in its site's availability. */
  public boolean maySell() {
    return this == STOCK || this == DISPLAY;
  }
}
