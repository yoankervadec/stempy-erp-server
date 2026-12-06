package com.lesconstructionssapete.stempyerpserver.modules.pricing;

/** Where a price change is in its life (docs/ARCHITECTURE.md §32.4). */
public enum PriceChangeStatus {
  /** Being prepared: changeable, deletable. */
  DRAFT,
  /** Numbered and locked, waiting for its effective date. */
  APPROVED,
  /** Its prices took effect. */
  APPLIED,
  /** Approved, then called off before its date: nothing took effect. */
  CANCELLED
}
