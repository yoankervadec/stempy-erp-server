package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.JournalEntryRequest;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.LineRequest;

/**
 * The journal entries of a drawer session (docs/ARCHITECTURE.md §33.13), in
 * the base currency. Pure: the accounts are given, the caller checked them.
 *
 * <ul>
 * <li>Opening: a float above what the last session left comes from the safe
 * (till debited, safe credited); below it, the rest goes back.</li>
 * <li>Drop: safe debited, till credited. Paid out: the expense debited, till
 * credited. Paid in: till debited, the account credited. No sale: nothing.</li>
 * <li>Close: each counted tender's over or short against the over/short
 * account (over: the tender's account debited), then the cash counted less
 * what stays in the drawer from the till to the safe.</li>
 * </ul>
 */
final class SessionJournal {

  static final String SESSION_SOURCE = "pos.session";
  static final String MOVEMENT_SOURCE = "pos.cash-movement";

  private SessionJournal() {
  }

  /** A counted tender's difference: its account (the till for cash), counted less expected. */
  record Difference(long accountId, String tenderCode, BigDecimal overShort) {
  }

  /** "R1-12": the register's code and the session's number. */
  static String sessionNo(String registerCode, int sessionNo) {
    return registerCode + "-" + sessionNo;
  }

  /** "R1-12/3": the session's, then the movement's number. */
  static String movementNo(String sessionNo, int movementNo) {
    return sessionNo + "/" + movementNo;
  }

  /** Empty when the float is what the drawer held. */
  static Optional<JournalEntryRequest> opening(LocalDate date, long sessionId, String sessionNo,
      BigDecimal floatFromSafe, long tillAccountId, Long safeAccountId) {
    if (floatFromSafe.signum() == 0) {
      return Optional.empty();
    }
    BigDecimal amount = floatFromSafe.abs();
    boolean fromSafe = floatFromSafe.signum() > 0;
    return Optional.of(JournalEntryRequest.of(date, "POS session " + sessionNo + " - opening float")
        .source(SESSION_SOURCE, sessionId, sessionNo)
        .line(fromSafe ? LineRequest.debit(tillAccountId, amount) : LineRequest.debit(safeAccountId, amount))
        .line(fromSafe ? LineRequest.credit(safeAccountId, amount) : LineRequest.credit(tillAccountId, amount)));
  }

  /** Empty for NO_SALE. {@code accountId}: the safe for a drop, the movement's account otherwise. */
  static Optional<JournalEntryRequest> movement(LocalDate date, long movementId, String movementNo,
      CashMovementKind kind, BigDecimal amount, long tillAccountId, Long accountId) {
    String what = switch (kind) {
      case DROP -> "drop to the safe";
      case PAID_IN -> "paid in";
      case PAID_OUT -> "paid out";
      case NO_SALE -> null;
    };
    if (what == null) {
      return Optional.empty();
    }
    JournalEntryRequest entry = JournalEntryRequest.of(date, "POS " + movementNo + " - " + what)
        .source(MOVEMENT_SOURCE, movementId, movementNo);
    return Optional.of(kind == CashMovementKind.PAID_IN
        ? entry.line(LineRequest.debit(tillAccountId, amount)).line(LineRequest.credit(accountId, amount))
        : entry.line(LineRequest.debit(accountId, amount)).line(LineRequest.credit(tillAccountId, amount)));
  }

  /**
   * Empty when nothing was over or short and no cash goes to the safe.
   *
   * @param toSafe the cash counted less what stays in the drawer (0 or more)
   */
  static Optional<JournalEntryRequest> closing(LocalDate date, long sessionId, String sessionNo,
      List<Difference> differences, Long overShortAccountId, BigDecimal toSafe, Long tillAccountId,
      Long safeAccountId) {
    JournalEntryRequest entry = JournalEntryRequest.of(date, "POS session " + sessionNo + " - close")
        .source(SESSION_SOURCE, sessionId, sessionNo);
    boolean any = false;
    for (Difference d : differences) {
      BigDecimal amount = d.overShort().abs();
      if (d.overShort().signum() > 0) {
        entry = entry.line(LineRequest.debit(d.accountId(), amount).description(d.tenderCode() + " over"))
            .line(LineRequest.credit(overShortAccountId, amount).description(d.tenderCode() + " over"));
        any = true;
      } else if (d.overShort().signum() < 0) {
        entry = entry.line(LineRequest.debit(overShortAccountId, amount).description(d.tenderCode() + " short"))
            .line(LineRequest.credit(d.accountId(), amount).description(d.tenderCode() + " short"));
        any = true;
      }
    }
    if (toSafe.signum() > 0) {
      entry = entry.line(LineRequest.debit(safeAccountId, toSafe).description("cash to the safe"))
          .line(LineRequest.credit(tillAccountId, toSafe).description("cash to the safe"));
      any = true;
    }
    return any ? Optional.of(entry) : Optional.empty();
  }
}
