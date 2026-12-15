package com.lesconstructionssapete.stempyerpserver.modules.pos;

/**
 * Where a POS transaction is (docs/ARCHITECTURE.md §33.4): OPEN on a register
 * (at most one per register), SUSPENDED waiting for any register of its
 * store, then COMPLETED (step 4d) or VOIDED. Completed and voided ones never
 * change again.
 */
public enum TransactionStatus {
  OPEN, SUSPENDED, COMPLETED, VOIDED
}
