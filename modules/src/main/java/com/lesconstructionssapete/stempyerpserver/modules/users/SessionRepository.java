package com.lesconstructionssapete.stempyerpserver.modules.users;

import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * user_sessions. A session identifies a user only; the company is chosen per
 * request. Every time comparison uses an instant bound from Java (never NOW()
 * in SQL), so the rules don't depend on the MySQL session time zone.
 */
public class SessionRepository {

  public record NewSession(long userId, byte[] tokenHash, Instant createdAt, Instant expiresAt,
      String clientIp, String userAgent) {
  }

  /** @param workDate the session's work date (§23.15 C13); null: today */
  public record ActiveSession(long id, long userId, Instant lastSeenAt, LocalDate workDate) {
  }

  public void insert(UnitOfWork uow, NewSession s) {
    Jdbc.update(uow, """
        INSERT INTO user_sessions (company_id, user_id, token_hash, created_at, created_by, last_seen_at, expires_at,
          client_ip, user_agent)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        SystemActor.COMPANY_ID, s.userId(), s.tokenHash(), s.createdAt(), s.userId(), s.createdAt(), s.expiresAt(),
        truncate(s.clientIp(), 45), truncate(s.userAgent(), 255));
  }

  /**
   * The session for this token if it is live: not revoked, not past its
   * lifetime, used since {@code idleCutoff}, and its user still enabled.
   * Company access is checked per request (CompanyAccess), not here.
   */
  public Optional<ActiveSession> findActive(UnitOfWork uow, byte[] tokenHash, Instant now, Instant idleCutoff) {
    return Jdbc.queryFirst(uow, """
        SELECT s.id, s.user_id, s.last_seen_at, s.work_date
        FROM user_sessions s
        JOIN users u ON u.id = s.user_id
        WHERE s.token_hash = ?
          AND s.revoked_at IS NULL
          AND s.expires_at > ?
          AND s.last_seen_at > ?
          AND u.is_enabled = TRUE AND u.deleted_at IS NULL""",
        rs -> new ActiveSession(rs.getLong("id"), rs.getLong("user_id"), Timestamps.read(rs, "last_seen_at"),
            rs.getObject("work_date", LocalDate.class)),
        tokenHash, now, idleCutoff);
  }

  /** expires_at of the unrevoked session with this token, if any. */
  public Optional<Instant> findExpiresAt(UnitOfWork uow, byte[] tokenHash) {
    return Jdbc.queryFirst(uow,
        "SELECT expires_at FROM user_sessions WHERE token_hash = ? AND revoked_at IS NULL",
        rs -> Timestamps.read(rs, "expires_at"), tokenHash);
  }

  public void touch(UnitOfWork uow, long sessionId, Instant now) {
    Jdbc.update(uow, "UPDATE user_sessions SET last_seen_at = ? WHERE id = ?", now, sessionId);
  }

  /** The work date of the live session with this token (null: today); 0 if there is none. */
  public int setWorkDate(UnitOfWork uow, byte[] tokenHash, LocalDate workDate) {
    return Jdbc.update(uow, "UPDATE user_sessions SET work_date = ? WHERE token_hash = ? AND revoked_at IS NULL",
        workDate, tokenHash);
  }

  public int revoke(UnitOfWork uow, byte[] tokenHash, Instant now) {
    return Jdbc.update(uow,
        "UPDATE user_sessions SET revoked_at = ? WHERE token_hash = ? AND revoked_at IS NULL", now, tokenHash);
  }

  public int revokeAllForUser(UnitOfWork uow, long userId, Instant now) {
    return Jdbc.update(uow,
        "UPDATE user_sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL", now, userId);
  }

  /** Revokes every live session of the user but the one with this token. */
  public int revokeOthersForUser(UnitOfWork uow, long userId, byte[] keepTokenHash, Instant now) {
    return Jdbc.update(uow, "UPDATE user_sessions SET revoked_at = ?"
        + " WHERE user_id = ? AND revoked_at IS NULL AND token_hash <> ?", now, userId, keepTokenHash);
  }

  /** Housekeeping at login: drops this user's sessions that can never be used again. */
  public int deleteDeadForUser(UnitOfWork uow, long userId, Instant now, Instant idleCutoff) {
    return Jdbc.update(uow, "DELETE FROM user_sessions WHERE user_id = ?"
        + " AND (revoked_at IS NOT NULL OR expires_at <= ? OR last_seen_at <= ?)", userId, now, idleCutoff);
  }

  /**
   * Housekeeping for everyone: deletes up to {@code limit} sessions that can
   * never be used again (revoked, past their lifetime, or idle since
   * {@code idleCutoff}). Call in a loop until it returns less than the limit.
   */
  public int deleteDead(UnitOfWork uow, Instant now, Instant idleCutoff, int limit) {
    return Jdbc.update(uow, """
        DELETE FROM user_sessions
        WHERE revoked_at IS NOT NULL OR expires_at <= ? OR last_seen_at <= ?
        ORDER BY id
        LIMIT ?""", now, idleCutoff, limit);
  }

  private static String truncate(String s, int max) {
    return (s == null || s.length() <= max) ? s : s.substring(0, max);
  }
}
