package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

/**
 * How an INVENTORY product's outgoing stock is costed (docs/ARCHITECTURE.md
 * §30.7). Stored per product from the start so FIFO can come later.
 */
public enum CostingMethod {
  /** Moving average per (product, location). */
  AVERAGE
}
