package com.lesconstructionssapete.stempyerpserver.modules.sales;

/** What a sales register entry posted, one link each (docs/ARCHITECTURE.md §28.12). */
public enum RegisterLinkKind {
  INVOICE,
  CREDIT_NOTE,
  GL_ENTRY,
  CUSTOMER_LEDGER_ENTRY,
  STORED_VALUE_ENTRY
}
