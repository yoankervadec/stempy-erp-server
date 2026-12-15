package com.lesconstructionssapete.stempyerpserver.modules.pos;

/**
 * What a POS transaction's line does (docs/ARCHITECTURE.md §33.4). SALE only
 * so far: a product taken now (cash and carry). RETURN, ORDER, PICKUP,
 * GIFT_CARD, PRICE_ADJUSTMENT and FEE come with their steps (§33.15).
 */
public enum LineKind {
  SALE
}
