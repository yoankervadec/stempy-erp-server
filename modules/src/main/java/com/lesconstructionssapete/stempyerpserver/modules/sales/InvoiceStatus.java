package com.lesconstructionssapete.stempyerpserver.modules.sales;

/** Where a sales invoice is in its life (docs/ARCHITECTURE.md §28.1, §28.7). */
public enum InvoiceStatus {
  /** Editable, deletable, no number, nothing in the books. */
  DRAFT,
  /** Numbered, in the books, entirely locked. */
  POSTED,
  /** An invoice its posted credit notes credited in full; locked like a posted one. */
  CANCELLED
}
