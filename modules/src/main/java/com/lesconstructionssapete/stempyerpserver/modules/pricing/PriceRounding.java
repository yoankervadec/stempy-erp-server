package com.lesconstructionssapete.stempyerpserver.modules.pricing;

/**
 * Which way a price goes to reach its ending (docs/ARCHITECTURE.md §32.4,
 * the fill action adjustPrices): with the ending .99, 12.34 goes UP to 12.99,
 * DOWN to 11.99, and to the NEAREST, 11.99.
 */
public enum PriceRounding {
  UP, NEAREST, DOWN
}
