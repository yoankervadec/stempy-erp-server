package com.lesconstructionssapete.stempyerpserver.modules.inventory;

/** What an inventory journal line is (docs/ARCHITECTURE.md §30.8). */
public enum JournalLineType {
  /** An opening balance: incoming, against the setup's opening account. */
  OPENING,
  /** A correction, either way, against the adjustment account. */
  ADJUSTMENT
}
