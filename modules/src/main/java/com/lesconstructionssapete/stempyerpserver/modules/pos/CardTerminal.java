package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * The card terminal the server sends amounts to (docs/ARCHITECTURE.md §33.5,
 * stage 2), so the cashier records nothing of a card payment. A payment is
 * PENDING until an answer comes. Only the mock exists (MockCardTerminal),
 * asked inside the payment's transaction; a real one (Moneris) is sent the
 * amount, and called outside any transaction.
 */
interface CardTerminal {

  /**
   * @param status    PENDING: no answer yet
   * @param reference the approval code, once APPROVED; null otherwise
   * @param cardLast4 likewise
   * @param message   why it wasn't taken; null when PENDING or APPROVED
   */
  record Answer(PaymentStatus status, String reference, String cardLast4, String message) {
  }

  /** What became of a payment ({@code amount} below zero: a refund) sent at {@code sentAt}. */
  Answer answer(BigDecimal amount, Instant sentAt, Instant now);

  /** Takes an approved payment back; false when the terminal refuses. */
  boolean voidPayment(BigDecimal amount);
}
