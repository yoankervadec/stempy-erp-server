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
  /**
   * A payment: below zero. Taken at the till, applied to the invoice it paid;
   * received in the back office (§33.15 step 7), applied to what it pays.
   */
  PAYMENT,
  /** Money given back at the till (§33.10): above zero, applied to the credit note it refunds. */
  REFUND,
  /**
   * A back-office payment taken back (§33.15 step 7): above zero, the
   * payment's amount, applied to the payment once its applications are
   * undone, so both are settled and what it paid is owed again.
   */
  PAYMENT_REVERSAL
}
