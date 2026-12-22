package com.lesconstructionssapete.stempyerpserver.modules.pos;

/** What a tender type is (docs/ARCHITECTURE.md §33.5). Later: FINANCING, OTHER. */
public enum TenderKind {
  /** Kept in the register's till (its cash account); the only one that gives change. */
  CASH,
  /** Number and bank recorded; undeposited cheques until the bank deposit. */
  CHEQUE,
  /** One tender type per brand (Visa, Mastercard, Interac debit): the processor's statement matches per brand. */
  CARD,
  GIFT_CARD,
  STORE_CREDIT,
  /**
   * Charged to the customer's account (§33.15 step 7c1): no money and no
   * account of its own, the sale's invoice left open on the customer ledger
   * until it is paid. Only for a customer with a credit limit, within it,
   * else with pos.account.overLimit or an approval.
   */
  ON_ACCOUNT
}
