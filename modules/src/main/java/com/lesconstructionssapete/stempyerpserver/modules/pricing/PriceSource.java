package com.lesconstructionssapete.stempyerpserver.modules.pricing;

/** What wrote a dated price (docs/ARCHITECTURE.md §32.2). */
public enum PriceSource {
  /** The price the product was created with (or had when pricing arrived, V31). */
  INITIAL,
  /** An applied price change; the source id is the change's. */
  PRICE_CHANGE
}
