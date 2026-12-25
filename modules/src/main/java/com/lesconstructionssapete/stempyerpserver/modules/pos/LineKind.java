package com.lesconstructionssapete.stempyerpserver.modules.pos;

/**
 * What a cart's line does (docs/ARCHITECTURE.md §33.4). ORDER,
 * PICKUP, GIFT_CARD and FEE come with their steps (§33.15).
 */
public enum LineKind {
  /** A product taken now (cash and carry). */
  SALE,
  /** Units brought back of a line of a completed transaction's invoice (§33.10, step 5a). */
  RETURN,
  /**
   * Money back on a line of a completed transaction's invoice whose price dropped
   * since (§33.10, step 5c): the difference per unit still held, no goods.
   */
  PRICE_ADJUSTMENT,
  /** Money taken or given back in a tender (§33.5): written by the payment routes, never sent on a line. */
  PAYMENT;

  /** A product's line: anything but a payment. */
  public boolean isProduct() {
    return this != PAYMENT;
  }
}
