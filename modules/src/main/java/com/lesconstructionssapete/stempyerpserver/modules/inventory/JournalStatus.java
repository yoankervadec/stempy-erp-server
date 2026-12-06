package com.lesconstructionssapete.stempyerpserver.modules.inventory;

/** Where an inventory journal is in its life (docs/ARCHITECTURE.md §30.8). */
public enum JournalStatus {
  /** Saved, changeable, not in the ledger. */
  DRAFT,
  /** Numbered, its stock moved and in the books, entirely locked. */
  POSTED
}
