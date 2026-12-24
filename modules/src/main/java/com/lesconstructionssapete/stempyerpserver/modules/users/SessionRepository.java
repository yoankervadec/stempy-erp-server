package com.lesconstructionssapete.stempyerpserver.modules.users;

import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * user_sessions. An account session identifies a user only; the company is
 * chosen per request. A POS session (docs/ARCHITECTURE.md §37.6) is a row
 * under an account session (parent_session_id, same user_id) that also names
 * a company, an employee and a workstation; it lives only while its parent
 * does, and ends with it. An account session bound to a till (§37.8) names
 * the company and the workstation but no employee and no parent: it has no
 * idle timeout, and works only on that workstation.
 *
 * Every time comparison uses an instant bound from Java (never NOW() in SQL),
 * so the rules don't depend on the MySQL session time zone.
 */
public class SessionRepository {

  public record NewSession(long userId, byte[] tokenHash, Instant createdAt, Instant expiresAt,
      String clientIp, String userAgent) {
  }

  /** A POS session to open under {@code parentId}. */
  public record NewPosSession(long parentId, long userId, byte[] tokenHash, Instant createdAt, Instant expiresAt,
      long companyId, long employeeId, long workstationId, String clientIp, String userAgent) {
  }

  /**
   * @param workDate the session's work date (§23.15 C13); null: today
   * @param parentId the account session of a POS session; null for an
   *                 account session
   * @param posCompanyId the company of a POS session or of a till's account
   *                 session, and workstationId likewise; null for another
   *                 account session
   * @param employeeId a POS session's only
   * @param parentLastSeenAt when the parent was last used; null without one
   */
  public record ActiveSession(long id, long userId, Instant lastSeenAt, LocalDate workDate, Long parentId,
      Long posCompanyId, Long employeeId, Long workstationId, Instant parentLastSeenAt) {

    public boolean isPos() {
      return parentId != null;
    }

    /** An account session bound to a till. */
    public boolean isTill() {
      return parentId == null && workstationId != null;
    }
  }

  /** An unrevoked POS session, as GET /pos/session shows it. */
  public record PosSessionRow(long companyId, long employeeId, long workstationId, Instant expiresAt) {
  }

  /** A live account session, as a POS session is opened under it. */
  public record AccountSession(long id, long userId, Instant expiresAt, Long workstationId) {
  }

  /** How long an unrevoked session can last; till: an account session bound to a till, which never idles out. */
  public record SessionEnd(Instant expiresAt, boolean till) {
  }

  /** An account session bound to a till: it has no idle timeout. */
  private static final String TILL = "(%1$s.parent_session_id IS NULL AND %1$s.workstation_id IS NOT NULL)";

  /** Dead: revoked, past its lifetime, or idle since the cutoff (the POS one for a POS session; none for a till's). */
  private static final String DEAD = "(%1$s.revoked_at IS NOT NULL OR %1$s.expires_at <= ? OR (%1$s.last_seen_at <= ?"
      + " AND NOT " + TILL + "))";

  public void insert(UnitOfWork uow, NewSession s) {
    Jdbc.update(uow, """
        INSERT INTO user_sessions (company_id, user_id, token_hash, created_at, created_by, last_seen_at, expires_at,
          client_ip, user_agent)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        SystemActor.COMPANY_ID, s.userId(), s.tokenHash(), s.createdAt(), s.userId(), s.createdAt(), s.expiresAt(),
        truncate(s.clientIp(), 45), truncate(s.userAgent(), 255));
  }

  public void insertPos(UnitOfWork uow, NewPosSession s) {
    Jdbc.update(uow, """
        INSERT INTO user_sessions (company_id, user_id, token_hash, created_at, created_by, last_seen_at, expires_at,
          client_ip, user_agent, parent_session_id, pos_company_id, employee_id, workstation_id)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        SystemActor.COMPANY_ID, s.userId(), s.tokenHash(), s.createdAt(), s.userId(), s.createdAt(), s.expiresAt(),
        truncate(s.clientIp(), 45), truncate(s.userAgent(), 255), s.parentId(), s.companyId(), s.employeeId(),
        s.workstationId());
  }

  /**
   * The session for this token if it is live: not revoked, not past its
   * lifetime, used since its idle cutoff ({@code posIdleCutoff} for a POS
   * session), and its user still enabled; a POS session also needs its
   * account session live. Company access is checked per request
   * (CompanyAccess), not here.
   */
  public Optional<ActiveSession> findActive(UnitOfWork uow, byte[] tokenHash, Instant now, Instant idleCutoff,
      Instant posIdleCutoff) {
    return Jdbc.queryFirst(uow, """
        SELECT s.id, s.user_id, s.last_seen_at, s.work_date, s.parent_session_id, s.pos_company_id,
          s.employee_id, s.workstation_id, p.last_seen_at AS parent_last_seen_at
        FROM user_sessions s
        JOIN users u ON u.id = s.user_id
        LEFT JOIN user_sessions p ON p.id = s.parent_session_id
        WHERE s.token_hash = ?
          AND s.revoked_at IS NULL
          AND s.expires_at > ?
          AND (s.last_seen_at > IF(s.parent_session_id IS NULL, ?, ?) OR %s)
          AND u.is_enabled = TRUE AND u.deleted_at IS NULL
          AND (s.parent_session_id IS NULL
            OR (p.revoked_at IS NULL AND p.expires_at > ? AND (p.last_seen_at > ? OR %s)))"""
            .formatted(TILL.formatted("s"), TILL.formatted("p")),
        rs -> new ActiveSession(rs.getLong("id"), rs.getLong("user_id"), Timestamps.read(rs, "last_seen_at"),
            rs.getObject("work_date", LocalDate.class), rs.getObject("parent_session_id", Long.class),
            rs.getObject("pos_company_id", Long.class), rs.getObject("employee_id", Long.class),
            rs.getObject("workstation_id", Long.class), Timestamps.read(rs, "parent_last_seen_at")),
        tokenHash, now, idleCutoff, posIdleCutoff, now, idleCutoff);
  }

  /** The live account session (not a POS one) with this token, locked: a POS session is opened under it. */
  public Optional<AccountSession> findLiveAccountSessionForUpdate(UnitOfWork uow, byte[] tokenHash, Instant now,
      Instant idleCutoff) {
    return Jdbc.queryFirst(uow, """
        SELECT id, user_id, expires_at, workstation_id FROM user_sessions
        WHERE token_hash = ? AND parent_session_id IS NULL
          AND revoked_at IS NULL AND expires_at > ? AND (last_seen_at > ? OR workstation_id IS NOT NULL)
        FOR UPDATE""",
        rs -> new AccountSession(rs.getLong("id"), rs.getLong("user_id"), Timestamps.read(rs, "expires_at"),
            rs.getObject("workstation_id", Long.class)),
        tokenHash, now, idleCutoff);
  }

  /** Binds an account session to a till: this company's workstation, until {@code expiresAt} (§37.8). */
  public void bindToTill(UnitOfWork uow, long sessionId, long companyId, long workstationId, Instant expiresAt) {
    Jdbc.update(uow, "UPDATE user_sessions SET pos_company_id = ?, workstation_id = ?, expires_at = ?"
        + " WHERE id = ? AND parent_session_id IS NULL", companyId, workstationId, expiresAt, sessionId);
  }

  /** How long the unrevoked session with this token can last, if any. */
  public Optional<SessionEnd> findEnd(UnitOfWork uow, byte[] tokenHash) {
    return Jdbc.queryFirst(uow,
        "SELECT expires_at, " + TILL.formatted("user_sessions") + " AS till FROM user_sessions"
            + " WHERE token_hash = ? AND revoked_at IS NULL",
        rs -> new SessionEnd(Timestamps.read(rs, "expires_at"), rs.getBoolean("till")), tokenHash);
  }

  /** The unrevoked POS session with this token; empty for an account session's or an unknown token. */
  public Optional<PosSessionRow> findPos(UnitOfWork uow, byte[] tokenHash) {
    return Jdbc.queryFirst(uow, """
        SELECT pos_company_id, employee_id, workstation_id, expires_at FROM user_sessions
        WHERE token_hash = ? AND parent_session_id IS NOT NULL AND revoked_at IS NULL""",
        rs -> new PosSessionRow(rs.getLong("pos_company_id"), rs.getLong("employee_id"),
            rs.getLong("workstation_id"), Timestamps.read(rs, "expires_at")),
        tokenHash);
  }

  /** Whether the session with this token is a POS session (false for an unknown token). */
  public boolean isPos(UnitOfWork uow, byte[] tokenHash) {
    return Jdbc.queryFirst(uow, "SELECT parent_session_id IS NOT NULL FROM user_sessions WHERE token_hash = ?",
        rs -> rs.getBoolean(1), tokenHash).orElse(false);
  }

  public void touch(UnitOfWork uow, long sessionId, Instant now) {
    Jdbc.update(uow, "UPDATE user_sessions SET last_seen_at = ? WHERE id = ?", now, sessionId);
  }

  /** The work date of the live session with this token (null: today); 0 if there is none. */
  public int setWorkDate(UnitOfWork uow, byte[] tokenHash, LocalDate workDate) {
    return Jdbc.update(uow, "UPDATE user_sessions SET work_date = ? WHERE token_hash = ? AND revoked_at IS NULL",
        workDate, tokenHash);
  }

  /** Ends the session with this token and, for an account session, its POS sessions. */
  public int revoke(UnitOfWork uow, byte[] tokenHash, Instant now) {
    int ended = Jdbc.update(uow,
        "UPDATE user_sessions SET revoked_at = ? WHERE token_hash = ? AND revoked_at IS NULL", now, tokenHash);
    revokePosSessionsOf(uow, tokenHash, now);
    return ended;
  }

  /** Ends the live POS sessions under the account session with this token. */
  public int revokePosSessionsOf(UnitOfWork uow, byte[] parentTokenHash, Instant now) {
    return Jdbc.update(uow, """
        UPDATE user_sessions c JOIN user_sessions p ON p.id = c.parent_session_id
        SET c.revoked_at = ?
        WHERE p.token_hash = ? AND c.revoked_at IS NULL""", now, parentTokenHash);
  }

  /** Ends the POS session with this token; an account session's token is left alone. */
  public int revokePos(UnitOfWork uow, byte[] tokenHash, Instant now) {
    return Jdbc.update(uow, "UPDATE user_sessions SET revoked_at = ?"
        + " WHERE token_hash = ? AND parent_session_id IS NOT NULL AND revoked_at IS NULL", now, tokenHash);
  }

  /** Ends the live sessions on these workstations of the company: the POS ones, and the account ones bound there. */
  public int revokeSessionsAt(UnitOfWork uow, long companyId, Collection<Long> workstationIds, Instant now) {
    List<Object> params = new ArrayList<>();
    params.add(now);
    params.add(companyId);
    params.addAll(workstationIds);
    return Jdbc.update(uow, "UPDATE user_sessions SET revoked_at = ? WHERE pos_company_id = ? AND workstation_id IN ("
        + String.join(", ", Collections.nCopies(workstationIds.size(), "?")) + ") AND revoked_at IS NULL",
        params.toArray());
  }

  /** Ends the live POS sessions under this account session. */
  public int revokePosSessionsOf(UnitOfWork uow, long parentId, Instant now) {
    return Jdbc.update(uow,
        "UPDATE user_sessions SET revoked_at = ? WHERE parent_session_id = ? AND revoked_at IS NULL", now, parentId);
  }

  /** Every session of the user, POS sessions included (they share its user_id). */
  public int revokeAllForUser(UnitOfWork uow, long userId, Instant now) {
    return Jdbc.update(uow,
        "UPDATE user_sessions SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL", now, userId);
  }

  /**
   * Revokes every live session of the user but the one with this token: the
   * other account sessions with their POS sessions, and the POS sessions under
   * the one kept too (they have tokens of their own).
   */
  public int revokeOthersForUser(UnitOfWork uow, long userId, byte[] keepTokenHash, Instant now) {
    return Jdbc.update(uow, "UPDATE user_sessions SET revoked_at = ?"
        + " WHERE user_id = ? AND revoked_at IS NULL AND token_hash <> ?", now, userId, keepTokenHash);
  }

  /**
   * Housekeeping at login: drops this user's sessions that can never be used
   * again. POS sessions first (a dead one, or any under a dead account
   * session), since their rows point at their parent's.
   */
  public int deleteDeadForUser(UnitOfWork uow, long userId, Instant now, Instant idleCutoff,
      Instant posIdleCutoff) {
    int pos = Jdbc.update(uow, "DELETE c FROM user_sessions c JOIN user_sessions p ON p.id = c.parent_session_id"
        + " WHERE c.user_id = ? AND (" + DEAD.formatted("c") + " OR " + DEAD.formatted("p") + ")",
        userId, now, posIdleCutoff, now, idleCutoff);
    return pos + Jdbc.update(uow, "DELETE FROM user_sessions WHERE user_id = ? AND parent_session_id IS NULL"
        + " AND " + DEAD.formatted("user_sessions") + " AND " + NO_POS_SESSIONS, userId, now, idleCutoff);
  }

  /**
   * Housekeeping for everyone: deletes the dead POS sessions, then up to
   * {@code limit} dead account sessions (revoked, past their lifetime, or
   * idle since {@code idleCutoff}). Call in a loop until it returns less than
   * the limit.
   */
  public int deleteDead(UnitOfWork uow, Instant now, Instant idleCutoff, Instant posIdleCutoff, int limit) {
    int pos = Jdbc.update(uow, "DELETE c FROM user_sessions c JOIN user_sessions p ON p.id = c.parent_session_id"
        + " WHERE " + DEAD.formatted("c") + " OR " + DEAD.formatted("p"), now, posIdleCutoff, now, idleCutoff);
    return pos + Jdbc.update(uow, "DELETE FROM user_sessions WHERE parent_session_id IS NULL AND "
        + DEAD.formatted("user_sessions") + " AND " + NO_POS_SESSIONS + " ORDER BY id LIMIT ?",
        now, idleCutoff, limit);
  }

  /**
   * An account session no POS session points at any more (one opened since
   * the POS sessions were deleted keeps it). The derived table lets MySQL
   * read the table it deletes from.
   */
  private static final String NO_POS_SESSIONS = "id NOT IN (SELECT parent_session_id FROM (SELECT parent_session_id"
      + " FROM user_sessions WHERE parent_session_id IS NOT NULL) AS children)";

  private static String truncate(String s, int max) {
    return (s == null || s.length() <= max) ? s : s.substring(0, max);
  }
}
