package com.lesconstructionssapete.stempyerpserver.modules.pos;

/** What a cash movement of a drawer session is (docs/ARCHITECTURE.md §33.3). */
public enum CashMovementKind {
  /** Cash taken out of the drawer to the safe during the day. */
  DROP,
  /** Cash put in the drawer from elsewhere (change from the bank, a petty cash refill). */
  PAID_IN,
  /** Cash paid out of the drawer for a petty expense. */
  PAID_OUT,
  /** The drawer opened without a sale; no money moves. */
  NO_SALE
}
