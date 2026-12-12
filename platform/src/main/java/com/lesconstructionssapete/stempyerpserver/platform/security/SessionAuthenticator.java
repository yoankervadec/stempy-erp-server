package com.lesconstructionssapete.stempyerpserver.platform.security;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Resolves a session token to the caller. Implemented by the users module
 * (which owns the sessions table) and published in the ServiceRegistry; the
 * platform's AuthFilter only depends on this interface.
 *
 * An account session identifies a user only: the company is chosen per
 * request (see AuthFilter), and permissions depend on that company
 * (CompanyAccess). A POS session (docs/ARCHITECTURE.md §37.6) also names an
 * employee signed in at one workstation of one company, under the account's
 * session.
 */
public interface SessionAuthenticator {

  /**
   * The caller behind {@code token}, or empty if the token is unknown, expired,
   * idle too long, revoked, or its user is disabled; for a POS session, also
   * when the account session it belongs to has ended. Called on every
   * authenticated request.
   */
  Optional<Principal> authenticate(String token);

  /**
   * Ends the POS session with this token, in a transaction of its own: the
   * AuthFilter calls it when the session's employee may no longer work there,
   * so the session can't come back if that is undone. An account session's
   * token is left alone. The default does nothing: an authenticator that
   * never gives a POS session has none to end.
   */
  default void endPosSession(String token) {
  }

  /**
   * @param workDate the session's work date (§23.15 C13); null: it follows
   *                 the company's today
   * @param pos      what a POS session is bound to; null for an account
   *                 session
   */
  record Principal(long userId, LocalDate workDate, Pos pos) {

    public Principal(long userId) {
      this(userId, null, null);
    }

    public Principal(long userId, LocalDate workDate) {
      this(userId, workDate, null);
    }
  }

  /** A POS session's company, employee and workstation: it works only there, as them, on that computer. */
  record Pos(long companyId, long employeeId, long workstationId) {
  }
}
