package com.lesconstructionssapete.stempyerpserver.modules.pos;

/**
 * What a POS transaction's line does (docs/ARCHITECTURE.md §33.4). ORDER,
 * PICKUP, GIFT_CARD, PRICE_ADJUSTMENT and FEE come with their steps (§33.15).
 */
public enum LineKind {
  /** A product taken now (cash and carry). */
  SALE,
  /** Units of a sale line of a completed transaction brought back (§33.10, step 5a). */
  RETURN
}
