package com.lesconstructionssapete.stempyerpserver.modules.sales;

/** Why a commission entry was written (docs/ARCHITECTURE.md §33.11). */
public enum CommissionEntryKind {
  /** The invoice or credit note posted. */
  POSTING,
  /** A posted line moved to another sales staff member. */
  REASSIGNMENT
}
