package com.lesconstructionssapete.stempyerpserver.modules.sales;

/**
 * What a customer ledger entry records (docs/ARCHITECTURE.md §33.6).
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
  PAYMENT_REVERSAL,
  /**
   * Money paid ahead on a customer order (§33.15 step 9d2): below zero, held
   * on its order (customerOrderId) until the order's invoices apply it (step
   * 9e). Not on the account: balances, the ageing, statements and
   * applications leave it out, as its money sits in the deposits liability,
   * not in receivables.
   */
  DEPOSIT,
  /**
   * Money that left a customer order's deposits (§33.15 step 9f1): refunded
   * in tenders, or moved to another order of the customer (a DEPOSIT there).
   * Above zero, applied to the order's deposits, the oldest first; out of the
   * account like a deposit.
   */
  DEPOSIT_RETURN;

  /** A deposit or what left one: held on a customer order, not on the account. */
  public boolean isDeposit() {
    return this == DEPOSIT || this == DEPOSIT_RETURN;
  }
}
