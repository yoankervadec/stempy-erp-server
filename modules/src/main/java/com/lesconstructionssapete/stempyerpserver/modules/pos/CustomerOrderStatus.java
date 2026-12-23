package com.lesconstructionssapete.stempyerpserver.modules.pos;

/**
 * Where a customer order is (docs/ARCHITECTURE.md §33.8): OPEN when taken
 * (§33.15 step 9d1). PARTLY_READY and READY (its lines' stock at hand),
 * PARTLY_FULFILLED and FULFILLED (picked up or delivered) come with step 9e,
 * CANCELLED with step 9f.
 */
public enum CustomerOrderStatus {
  OPEN, PARTLY_READY, READY, PARTLY_FULFILLED, FULFILLED, CANCELLED
}
