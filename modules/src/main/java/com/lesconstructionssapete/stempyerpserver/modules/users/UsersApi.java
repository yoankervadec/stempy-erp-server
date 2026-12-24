package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Public API of the users module, published in the ServiceRegistry. Used by
 * the server's CLI commands, by pricing for limits per role (§32.7), by
 * devices for store accounts (§36.6), and by the POS sign-in (§37.6).
 */
public interface UsersApi {

  /** One of a user's enabled roles in a company; allPermissions: a role that gives everything. */
  record RoleGrant(long roleId, boolean allPermissions) {
  }

  /**
   * Whether the user is enabled, with an enabled membership in the company,
   * which is enabled: someone who may work there (a store account, §37).
   */
  boolean isActiveMember(UnitOfWork uow, long companyId, long userId);

  /**
   * Opens a POS session under the live account session with this token
   * (docs/ARCHITECTURE.md §37.6), in the caller's transaction: it expires
   * with the account session, and replaces the account session's other POS
   * sessions. The first one binds the account session to the workstation,
   * for AuthSettings.tillLifetime and without an idle timeout (§37.8). The caller checked everything else (the store account, the
   * workstation, the employee's PIN).
   *
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.UnauthenticatedException
   *         SESSION_INVALID if that account session has ended
   */
  PosSession openPosSession(UnitOfWork uow, String accountToken, long companyId, long employeeId,
      long workstationId, String clientIp, String userAgent);

  /**
   * POS sign-out, in the caller's transaction: a POS session's token ends
   * that session; an account session's ends its POS sessions.
   */
  void endPosSessions(UnitOfWork uow, String token);

  /**
   * Ends the live POS sessions opened on these workstations of the company,
   * and the account sessions bound to them (§37.8), in the caller's transaction: devices calls it when a workstation's key
   * changes (paired again, or unpaired), so no session follows the
   * workstation to another computer.
   */
  void endPosSessionsAt(UnitOfWork uow, long companyId, Collection<Long> workstationIds);

  /**
   * The unrevoked POS session with this token, for GET /pos/session; empty
   * for an account session's token. Whether it is live is the AuthFilter's
   * check, made before.
   */
  Optional<PosSessionInfo> posSession(UnitOfWork uow, String token);

  /** A POS session as it stands: where and for whom it was opened, and how long it can last. */
  record PosSessionInfo(long companyId, long employeeId, long workstationId, Instant expiresAt,
      long idleTimeoutSeconds) {
  }

  /** A POS session just opened: the token exists in clear only here. */
  record PosSession(String token, Instant expiresAt, long idleTimeoutSeconds) {
    @Override
    public String toString() {
      return "PosSession[expiresAt=" + expiresAt + "]";
    }
  }

  /**
   * For devices, whose store accounts the sign-in and session answers show
   * per company (§36.6). Call it while the server starts (registerServices),
   * never per request.
   */
  void storeAccounts(StoreAccountLookup lookup);

  /** The site of the user's enabled store account in each company where they have one, by company. */
  @FunctionalInterface
  interface StoreAccountLookup {
    Map<Long, Long> sitesByCompany(UnitOfWork uow, long userId);
  }

  /** A user's enabled roles in a company (none without an enabled membership). */
  List<RoleGrant> roles(UnitOfWork uow, long companyId, long userId);

  /**
   * Sets (or replaces) the password of an existing user and ends all of that
   * user's sessions. The array is wiped afterwards.
   *
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException
   *         if no user has this user number
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException
   *         if the password is too short or too long
   */
  void setPassword(String userNo, char[] password);

  /**
   * Gives a user a role in a company, adding (or re-enabling) their membership
   * of it, and making it their default company if they had none. Idempotent;
   * effective on the user's next request.
   *
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException
   *         USER_NOT_FOUND, COMPANY_NOT_FOUND or ROLE_NOT_FOUND
   */
  void assignRole(String userNo, String companyCode, String roleCode);
}
