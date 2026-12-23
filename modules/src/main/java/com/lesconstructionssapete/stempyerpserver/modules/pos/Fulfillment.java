package com.lesconstructionssapete.stempyerpserver.modules.pos;

/**
 * How a customer order reaches its customer (docs/ARCHITECTURE.md §33.8,
 * §33.15 step 9d1): picked up at the store that took it, or delivered to its
 * address (posted in the back office through its sales orders).
 */
public enum Fulfillment {
  PICKUP, DELIVERY
}
