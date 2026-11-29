package com.lesconstructionssapete.stempyerpserver.modules.sales;

/** What a sales invoice is (docs/ARCHITECTURE.md §28.7); set when it is created, never changed. */
public enum InvoiceKind {
  /** The customer owes its total: receivables debited. */
  INVOICE,
  /** The customer is owed its total: the mirror entry, receivables credited. */
  CREDIT_NOTE
}
