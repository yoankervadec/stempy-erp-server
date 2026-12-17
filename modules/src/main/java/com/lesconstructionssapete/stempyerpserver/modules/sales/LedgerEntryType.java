package com.lesconstructionssapete.stempyerpserver.modules.sales;

/**
 * What a customer ledger entry records (docs/ARCHITECTURE.md §33.6). DEPOSIT
 * comes with customer orders.
 */
public enum LedgerEntryType {
  /** A posted invoice: owed, above zero. */
  INVOICE,
  /** A posted credit note: below zero, applied to the invoice it credits. */
  CREDIT_NOTE,
  /** A payment taken at the till: below zero, applied to the invoice it paid. */
  PAYMENT,
  /** Money given back at the till (§33.10): above zero, applied to the credit note it refunds. */
  REFUND
}
