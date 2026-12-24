package com.lesconstructionssapete.stempyerpserver.modules.pos;

/**
 * Where a payment at the till is (docs/ARCHITECTURE.md §33.5). Only APPROVED
 * counts as paid. A card payment sent to a CardTerminal starts PENDING; any
 * other is APPROVED when taken.
 */
public enum PaymentStatus {
  /** Sent to the terminal, which hasn't answered. */
  PENDING,
  APPROVED,
  /** Refused by the terminal. */
  DECLINED,
  /** Called off at the till before the terminal answered. */
  CANCELLED,
  /** The terminal never answered. */
  TIMED_OUT,
  /** Approved, then taken back before its cart completed. */
  VOIDED
}
