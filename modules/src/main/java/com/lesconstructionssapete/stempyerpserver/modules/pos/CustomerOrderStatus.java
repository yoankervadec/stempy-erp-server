package com.lesconstructionssapete.stempyerpserver.modules.pos;

/**
 * Where a customer order is (docs/ARCHITECTURE.md §33.8): OPEN when taken
 * (§33.15 step 9d1), PARTLY_FULFILLED once some of its lines left (picked up
 * or delivered, step 9e), FULFILLED once all did; CANCELLED comes with step
 * 9f. Whether a line is ready (its stock reserved) is not a status: the
 * allocation job decides it every minute, so it is read live (GET
 * /pos/customer-orders/{id}/pickup).
 */
public enum CustomerOrderStatus {
  OPEN, PARTLY_FULFILLED, FULFILLED, CANCELLED
}
