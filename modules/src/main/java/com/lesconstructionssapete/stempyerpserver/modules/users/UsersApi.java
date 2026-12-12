package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Instant;
import java.util.List;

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
   * sessions. The caller checked everything else (the store account, the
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

  /** A POS session just opened: the token exists in clear only here. */
  record PosSession(String token, Instant expiresAt, long idleTimeoutSeconds) {
    @Override
    public String toString() {
      return "PosSession[expiresAt=" + expiresAt + "]";
    }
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
