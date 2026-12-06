package com.lesconstructionssapete.stempyerpserver.modules.inventory;

/** What posting does when stock would go below zero (docs/ARCHITECTURE.md §30.1). */
public enum NegativeStockPolicy {
  /** Posted, silently. */
  ALLOW,
  /** Posted, with a warning to the caller. The company's default. */
  WARN,
  /** Refused: 409 INSUFFICIENT_STOCK. */
  BLOCK
}
