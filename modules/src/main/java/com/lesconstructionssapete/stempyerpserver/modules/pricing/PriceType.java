package com.lesconstructionssapete.stempyerpserver.modules.pricing;

/** What kind of price a dated price is (docs/ARCHITECTURE.md §32.2). */
public enum PriceType {
  /** The product's own price, changed by price changes. */
  REGULAR,
  /** A promotion's price for a while (§32.6); the lower of the two wins. */
  SALE
}
