package com.lesconstructionssapete.stempyerpserver.modules.pos;

/**
 * Where a payment at the till is (docs/ARCHITECTURE.md §33.5): APPROVED when
 * taken, VOIDED if taken back before its cart completes. A card payment is
 * voided on the terminal too.
 */
public enum PaymentStatus {
  APPROVED, VOIDED
}
