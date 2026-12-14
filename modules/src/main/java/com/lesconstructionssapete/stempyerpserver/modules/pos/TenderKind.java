package com.lesconstructionssapete.stempyerpserver.modules.pos;

/** What a tender type is (docs/ARCHITECTURE.md §33.5). Later: ON_ACCOUNT, FINANCING, OTHER. */
public enum TenderKind {
  /** Kept in the register's till (its cash account); the only one that gives change. */
  CASH,
  /** Number and bank recorded; undeposited cheques until the bank deposit. */
  CHEQUE,
  /** One tender type per brand (Visa, Mastercard, Interac debit): the processor's statement matches per brand. */
  CARD,
  GIFT_CARD,
  STORE_CREDIT
}
