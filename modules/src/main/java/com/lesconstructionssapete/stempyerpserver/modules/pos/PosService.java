package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.time.Clock;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi.PairedWorkstation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi.StoreAccountInfo;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteInfo;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.PosEmployee;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi.PosSession;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi.PosSessionInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ForbiddenException;
import com.lesconstructionssapete.stempyerpserver.platform.error.UnauthenticatedException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.EmployeeAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.LoginThrottle;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR for the POS sign-in and sign-out (docs/ARCHITECTURE.md §37.6),
 * and the platform's EmployeeAccess: what a POS session's employee may do,
 * checked on each of its requests.
 */
public class PosService implements EmployeeAccess {

  /** Selling at the POS, and so signing in to a till: an employee's POS role must give it. */
  public static final String SIGN_IN = "pos.sale.make";

  static final int MAX_EMPLOYEE_NO_LENGTH = 20; // employees.employee_no
  static final int MAX_PIN_LENGTH = 64; // a PIN is 4 to 8 digits: don't hash junk

  private final UnitOfWorkFactory uowFactory;
  private final UsersApi users;
  private final DevicesApi devices;
  private final InventoryApi inventory;
  private final StaffApi staff;
  private final LoginThrottle tillThrottle;
  private final Clock clock;

  public PosService(UnitOfWorkFactory uowFactory, UsersApi users, DevicesApi devices, InventoryApi inventory,
      StaffApi staff, LoginThrottle tillThrottle, Clock clock) {
    this.uowFactory = uowFactory;
    this.users = users;
    this.devices = devices;
    this.inventory = inventory;
    this.staff = staff;
    this.tillThrottle = tillThrottle;
    this.clock = clock;
  }

  /**
   * POST /pos/sign-in {employeeNo, pin}, with the store account's session.
   * Refusals, in this order:
   *
   * - 403 NOT_A_STORE_ACCOUNT: the account is no enabled store account in
   * the request's company;
   * - 403 DEVICE_NOT_PAIRED: no X-Device-Key, or not an enabled workstation
   * of the company;
   * - 403 STORE_MISMATCH: the workstation has no store, or another one;
   * - 429 LOGIN_RATE_LIMITED: too many failures on this till
   * (PosModule.TILL_MAX_FAILURES), or for this staff ID (StaffApi.checkPin);
   * - 401 INVALID_CREDENTIALS: an unknown or disabled employee, no PIN or a
   * wrong one, not allowed at this store, or no enabled POS role giving
   * {@value #SIGN_IN}. Nothing says which.
   *
   * On success: a POS session (UsersApi.openPosSession, replacing the
   * account session's earlier one), POS_SIGNED_IN on the employee's history.
   * The first one binds the account's session to this till (§37.8).
   *
   * @param accountToken the store account's session token
   * @param deviceKey    X-Device-Key as sent, or null
   */
  public PosSignIn signIn(RequestContext rc, String accountToken, String deviceKey, JsonNode body, String clientIp,
      String userAgent) {
    if (body == null || !body.isObject()) {
      throw new ValidationFailedException("The request body must be a JSON object");
    }
    var v = Validation.check();
    body.fieldNames().forEachRemaining(f -> {
      if (!f.equals("employeeNo") && !f.equals("pin")) {
        v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    });
    String employeeNo = text(v, body, "employeeNo");
    char[] pin = text(v, body, "pin") instanceof String s ? s.toCharArray() : new char[0];
    try {
      v.required("employeeNo", employeeNo).maxLength("employeeNo", employeeNo, MAX_EMPLOYEE_NO_LENGTH)
          .required("pin", pin).lengthBetween("pin", pin, 1, MAX_PIN_LENGTH)
          .throwIfInvalid();
      long companyId = rc.companyId();
      return uowFactory.execute(uow -> {
        StoreAccountInfo account = devices.storeAccount(uow, companyId, rc.userId())
            .filter(StoreAccountInfo::isEnabled)
            .orElseThrow(() -> new ForbiddenException("NOT_A_STORE_ACCOUNT",
                "Only a store account signs employees in to the POS"));
        PairedWorkstation till = (deviceKey == null ? Optional.<PairedWorkstation>empty()
            : devices.workstation(uow, companyId, deviceKey))
            .filter(PairedWorkstation::isEnabled)
            .orElseThrow(() -> new ForbiddenException("DEVICE_NOT_PAIRED",
                "This computer is not paired to an enabled workstation of this company"));
        if (till.siteId() == null || till.siteId() != account.siteId()) {
          throw new ForbiddenException("STORE_MISMATCH",
              "This workstation doesn't stand in the store account's store");
        }
        long store = account.siteId();
        String tillKey = "till|" + companyId + "|" + till.id();
        tillThrottle.reserve(tillKey); // counted before the check, so parallel guesses stop at the limit
        PosEmployee employee = staff.checkPin(uow, companyId, employeeNo, pin, store, SIGN_IN)
            .orElseThrow(() -> new UnauthenticatedException("INVALID_CREDENTIALS",
                "Invalid staff ID or PIN"));
        tillThrottle.release(tillKey); // a success leaves the till's other failures counted

        PosSession session = users.openPosSession(uow, accountToken, companyId, employee.id(), till.id(),
            clientIp, userAgent);
        staff.recordPosSignIn(uow, companyId, employee.id(), till.id(), rc.userId(), rc.requestId(),
            clock.instant());
        return new PosSignIn(session.token(), session.expiresAt(), session.idleTimeoutSeconds(),
            signedIn(employee), new PosSignIn.Till(till.id(), till.code()), store(uow, companyId, store),
            companyId);
      });
    } finally {
      PasswordHasher.wipe(pin);
    }
  }

  /**
   * GET /pos/session, with a POS session's token (the AuthFilter checked it
   * just before): who is signed in, where, as it stands now; 401
   * SESSION_INVALID if it ended in between.
   */
  public PosSessionView session(String token) {
    return uowFactory.executeReadOnly(uow -> {
      PosSessionInfo s = users.posSession(uow, token).orElseThrow(PosService::sessionInvalid);
      PairedWorkstation till = devices.workstationById(uow, s.companyId(), s.workstationId())
          .filter(w -> w.siteId() != null).orElseThrow(PosService::sessionInvalid);
      PosEmployee employee = staff.posEmployee(uow, s.companyId(), s.employeeId(), till.siteId())
          .orElseThrow(PosService::sessionInvalid);
      return new PosSessionView(s.expiresAt(), s.idleTimeoutSeconds(), signedIn(employee),
          new PosSignIn.Till(till.id(), till.code()), store(uow, s.companyId(), till.siteId()), s.companyId());
    });
  }

  /** POST /pos/sign-out: UsersApi.endPosSessions. */
  public void signOut(String token) {
    uowFactory.run(uow -> users.endPosSessions(uow, token));
  }

  // ---- EmployeeAccess ----

  /**
   * Empty when the workstation is disabled, gone or has no store, the
   * account is no longer that store's enabled store account or may no longer
   * work in the company (UsersApi.isActiveMember), or the employee may no
   * longer sign in there ({@value #SIGN_IN}, StaffApi.posPermissions). The
   * AuthFilter then ends the session.
   */
  @Override
  public Optional<Set<String>> posPermissions(long userId, long companyId, long employeeId, long workstationId) {
    return uowFactory.executeReadOnly(uow -> {
      Optional<Long> store = tillStore(uow, userId, companyId, workstationId);
      if (store.isEmpty()) {
        return Optional.<Set<String>>empty();
      }
      Set<String> permissions = staff.posPermissions(uow, companyId, employeeId, store.get());
      return permissions.contains(SIGN_IN) ? Optional.of(permissions) : Optional.<Set<String>>empty();
    });
  }

  @Override
  public boolean tillAllowed(long userId, long companyId, long workstationId) {
    return uowFactory.executeReadOnly(uow -> tillStore(uow, userId, companyId, workstationId).isPresent());
  }

  /** The workstation's store, when this account may work there: empty for the reasons of posPermissions. */
  private Optional<Long> tillStore(UnitOfWork uow, long userId, long companyId, long workstationId) {
    return devices.workstationById(uow, companyId, workstationId)
        .filter(PairedWorkstation::isEnabled).map(PairedWorkstation::siteId)
        .filter(store -> devices.storeAccount(uow, companyId, userId)
            .filter(a -> a.isEnabled() && a.siteId() == store).isPresent()
            && users.isActiveMember(uow, companyId, userId));
  }

  private static PosSignIn.SignedInEmployee signedIn(PosEmployee e) {
    return new PosSignIn.SignedInEmployee(e.id(), e.employeeNo(), e.name(),
        new PosSignIn.PosRole(e.posRole().id(), e.posRole().code(), e.posRole().name()),
        PosSignIn.Limits.of(e.limits()));
  }

  private PosSignIn.Store store(UnitOfWork uow, long companyId, long siteId) {
    SiteInfo site = inventory.sites(uow, companyId, Set.of(siteId)).get(siteId);
    return new PosSignIn.Store(siteId, site == null ? null : site.code(), site == null ? null : site.name());
  }

  private static UnauthenticatedException sessionInvalid() {
    return new UnauthenticatedException("SESSION_INVALID", "The session is invalid or has expired");
  }

  /** The field's text (null if missing or null); INVALID_TYPE unless a string. */
  private static String text(Validation v, JsonNode body, String field) {
    JsonNode n = body.get(field);
    if (n != null && !n.isNull() && !n.isTextual()) {
      v.add(field, "INVALID_TYPE", "must be a string");
    }
    return n != null && n.isTextual() ? n.textValue() : null;
  }
}
