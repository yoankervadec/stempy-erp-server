package com.lesconstructionssapete.stempyerpserver.modules.sales;

/**
 * What a customer ledger entry records (docs/ARCHITECTURE.md §33.6). DEPOSIT
 * and REFUND come with customer orders and returns.
 */
public enum LedgerEntryType {
  /** A posted invoice: owed, above zero. */
  INVOICE,
  /** A posted credit note: below zero, applied to the invoice it credits. */
  CREDIT_NOTE,
  /** A payment taken at the till: below zero, applied to the invoice it paid. */
  PAYMENT
}
