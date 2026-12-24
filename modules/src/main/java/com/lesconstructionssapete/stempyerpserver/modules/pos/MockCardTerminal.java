package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Stands in for the Moneris terminal until its adapter exists: takes the time
 * a customer takes, then approves, charging nobody. A few exact amounts, paid
 * or refunded, answer otherwise, to try those cases. Its approval codes start
 * with "MOCK-" and its card ends in 0000, so its payments are never taken for
 * real ones. It keeps nothing: the answer follows from the amount and the
 * time, so a pending payment outlives a restart.
 */
final class MockCardTerminal implements CardTerminal {

  static final String REFERENCE_PREFIX = "MOCK-";
  static final String CARD_LAST4 = "0000";
  static final Duration DELAY = Duration.ofSeconds(5);
  static final Duration TIMEOUT = Duration.ofSeconds(30);

  static final BigDecimal DECLINED = new BigDecimal("1.01");
  static final BigDecimal NO_ANSWER = new BigDecimal("1.02");
  /** Approved, but it can't be voided. */
  static final BigDecimal VOID_REFUSED = new BigDecimal("1.03");

  @Override
  public Answer answer(BigDecimal amount, Instant sentAt, Instant now) {
    Duration waited = Duration.between(sentAt, now);
    boolean silent = is(amount, NO_ANSWER);
    if (waited.compareTo(silent ? TIMEOUT : DELAY) < 0) {
      return new Answer(PaymentStatus.PENDING, null, null, null);
    }
    if (silent) {
      return new Answer(PaymentStatus.TIMED_OUT, null, null, "No answer from the terminal");
    }
    if (is(amount, DECLINED)) {
      return new Answer(PaymentStatus.DECLINED, null, null, "Insufficient funds");
    }
    return new Answer(PaymentStatus.APPROVED,
        REFERENCE_PREFIX + "%06d".formatted(ThreadLocalRandom.current().nextInt(1_000_000)), CARD_LAST4, null);
  }

  @Override
  public boolean voidPayment(BigDecimal amount) {
    return !is(amount, VOID_REFUSED);
  }

  private static boolean is(BigDecimal amount, BigDecimal special) {
    return amount.abs().compareTo(special) == 0;
  }
}
