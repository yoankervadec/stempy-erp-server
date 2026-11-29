package com.lesconstructionssapete.stempyerpserver.modules.sales;

/** Where a sales invoice is in its life (docs/ARCHITECTURE.md §28.1). CANCELLED comes with credit notes. */
public enum InvoiceStatus {
  /** Editable, deletable, no number, nothing in the books. */
  DRAFT,
  /** Numbered, in the books, entirely locked. */
  POSTED
}
