package com.lesconstructionssapete.stempyerpserver.platform.security;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import com.lesconstructionssapete.stempyerpserver.platform.error.BadRequestException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ForbiddenException;
import com.lesconstructionssapete.stempyerpserver.platform.error.UnauthenticatedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionAuthenticator.Pos;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionAuthenticator.Principal;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionAuthenticator.Till;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;

import io.javalin.http.Context;

/**
 * Before-handler that turns "Authorization: Bearer &lt;session token&gt;" into
 * the request's caller. Installed by WebServer right after RequestIdFilter.
 *
 * - No Authorization header: the request stays anonymous. Public routes
 * (/health, /auth/login) work; routes that call RequestContexts.require get
 * 401.
 * - A header that is not a Bearer token, or a token that doesn't resolve: 401
 * immediately, even on public routes. A client sending a bad token has a bug
 * or a stale session and should hear about it.
 *
 * The company is chosen per request, when a route first calls
 * RequestContexts.require (so two browser tabs can work in two companies):
 *
 * - X-Company-Id header: must be a company the user may work in, else 403
 * COMPANY_ACCESS_DENIED; not a positive number: 400 INVALID_COMPANY_ID.
 * - No header: CompanyAccess.defaultCompany (the user's default, else their
 * only company), else 400 COMPANY_REQUIRED.
 *
 * The SYSTEM company (SystemActor.COMPANY_ID, docs/ARCHITECTURE.md §16.7) reaches only
 * system resources: a route not registered through Routes.alsoInSystemCompany
 * answers 403 SYSTEM_COMPANY there, and the caller holds only the permissions
 * of the modules that serve it (and the platform's), so /meta, /home and every
 * permission check show and allow nothing else.
 *
 * A POS session (docs/ARCHITECTURE.md §37.6) is checked as soon as its token
 * resolves, on every route:
 *
 * - its employee must still be allowed in the POS there (EmployeeAccess),
 * else the session is ended (SessionAuthenticator.endPosSession) and the
 * answer is 401 SESSION_INVALID: undoing the cause later doesn't bring it
 * back;
 * - its X-Device-Key must find its own workstation (WorkstationKeys), else
 * 403 DEVICE_NOT_PAIRED: a copied token is useless on another computer. The
 * session isn't ended: whoever sends a copied token shouldn't end the till's.
 * Pairing or unpairing the workstation ends its POS sessions instead.
 *
 * Its company is the session's: another X-Company-Id is 403
 * COMPANY_ACCESS_DENIED. It holds the account's back-office permissions (none
 * without a membership: 403 COMPANY_ACCESS_DENIED, as for an account session)
 * plus the employee's POS permissions.
 *
 * A till's account session (§37.8: a store account's, once an employee signed
 * in with it) is checked the same way: the account must still be allowed at
 * that till (EmployeeAccess.tillAllowed), else the session is ended and the
 * answer is 401 SESSION_INVALID; and its X-Device-Key must find that
 * workstation, else 403 DEVICE_NOT_PAIRED. Only GET /auth/session and
 * POST /auth/logout answer without the key: a client restoring its kept token
 * doesn't know the company yet, and so not which key to send. Its company is
 * the till's.
 */
public final class AuthFilter {

  public static final String HEADER = "Authorization";
  public static final String COMPANY_HEADER = "X-Company-Id";
  private static final String SCHEME = "Bearer ";
  /** What a till's account session may do without its device key: say whose it is, and end. */
  private static final Set<String> WITHOUT_KEY = Set.of("GET /auth/session", "POST /auth/logout");

  private final SessionAuthenticator authenticator;
  private final CompanyAccess access;
  private final Clock clock;
  private final Set<String> systemCompanyPermissions;
  private final WorkstationKeys workstations;
  private final EmployeeAccess employees;

  /** Without the POS: every POS session is refused (401 SESSION_INVALID). */
  public AuthFilter(SessionAuthenticator authenticator, CompanyAccess access, Clock clock,
      Set<String> systemCompanyPermissions) {
    this(authenticator, access, clock, systemCompanyPermissions, null, null);
  }

  /**
   * @param clock                    what "today" is read from, in the company's time zone (§23.15 C13)
   * @param systemCompanyPermissions what a request in the SYSTEM company may hold, at most
   * @param workstations             finds a POS session's computer; null: no module pairs any
   * @param employees                a POS session's employee's permissions; null: no POS
   */
  public AuthFilter(SessionAuthenticator authenticator, CompanyAccess access, Clock clock,
      Set<String> systemCompanyPermissions, WorkstationKeys workstations, EmployeeAccess employees) {
    this.authenticator = Objects.requireNonNull(authenticator, "authenticator");
    this.access = Objects.requireNonNull(access, "access");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.systemCompanyPermissions = Set.copyOf(systemCompanyPermissions);
    this.workstations = workstations;
    this.employees = employees;
  }

  public void handle(Context ctx) {
    Optional<String> token = bearerToken(ctx);
    if (token.isEmpty()) {
      return;
    }
    Principal p = authenticator.authenticate(token.get())
        .orElseThrow(AuthFilter::sessionInvalid);
    if (p.till() != null) {
      checkTill(ctx, token.get(), p);
      RequestContexts.setCaller(ctx, p.userId(), () -> resolveBound(ctx, p, p.till().companyId()));
      return;
    }
    if (p.pos() == null) {
      RequestContexts.setCaller(ctx, p.userId(), () -> resolve(ctx, p.userId(), p.workDate()));
      return;
    }
    Pos pos = p.pos();
    if (employees == null) {
      throw sessionInvalid();
    }
    Optional<Set<String>> allowed = employees.posPermissions(p.userId(), pos.companyId(), pos.employeeId(),
        pos.workstationId());
    if (allowed.isEmpty()) {
      authenticator.endPosSession(token.get());
      throw sessionInvalid();
    }
    Set<String> posPermissions = allowed.get();
    requireKeyOf(ctx, pos.companyId(), pos.workstationId());
    RequestContexts.setPosCaller(ctx, p.userId(), () -> resolvePos(ctx, p, posPermissions));
  }

  /** A till's account session: still allowed there, and from that computer. */
  private void checkTill(Context ctx, String token, Principal p) {
    Till till = p.till();
    if (employees == null) {
      throw sessionInvalid();
    }
    if (!employees.tillAllowed(p.userId(), till.companyId(), till.workstationId())) {
      authenticator.endTillSession(token);
      throw sessionInvalid();
    }
    if (!WITHOUT_KEY.contains(ctx.method() + " " + ctx.path())) {
      requireKeyOf(ctx, till.companyId(), till.workstationId());
    }
  }

  /** 403 DEVICE_NOT_PAIRED unless the request's X-Device-Key is this workstation's. */
  private void requireKeyOf(Context ctx, long companyId, long workstationId) {
    String deviceKey = DeviceKeys.fromRequest(ctx).orElse(null);
    if (workstations == null || deviceKey == null
        || !workstations.workstationId(companyId, deviceKey).equals(Optional.of(workstationId))) {
      throw new ForbiddenException("DEVICE_NOT_PAIRED",
          "This session works only on its own workstation: send its X-Device-Key");
    }
  }

  /** A session bound to a company: that one only, with the account's permissions there. */
  private RequestContext resolveBound(Context ctx, Principal p, long companyId) {
    if (requestedCompany(ctx).filter(id -> id != companyId).isPresent()) {
      throw new ForbiddenException("COMPANY_ACCESS_DENIED",
          "A till's session works only in the company it was opened in (" + companyId + ")");
    }
    return resolve(ctx, p.userId(), p.workDate(), companyId);
  }

  /** A POS session: its own company only, with the account's permissions there plus the employee's. */
  private RequestContext resolvePos(Context ctx, Principal p, Set<String> posPermissions) {
    long companyId = p.pos().companyId();
    RequestContext rc = resolveBound(ctx, p, companyId);
    Set<String> permissions = new HashSet<>(rc.permissions());
    permissions.addAll(posPermissions);
    return new RequestContext(rc.requestId(), rc.userId(), companyId, permissions, rc.language(),
        rc.companyZone(), rc.zone(), rc.today(), rc.chosenWorkDate(), p.pos().employeeId());
  }

  private static UnauthenticatedException sessionInvalid() {
    return new UnauthenticatedException("SESSION_INVALID", "The session is invalid or has expired");
  }

  private RequestContext resolve(Context ctx, long userId, LocalDate workDate) {
    long companyId = requestedCompany(ctx)
        .orElseGet(() -> {
          var fallback = access.defaultCompany(userId);
          if (fallback.isEmpty()) {
            throw new BadRequestException("COMPANY_REQUIRED",
                "Several companies are available; choose one with the " + COMPANY_HEADER + " header");
          }
          return fallback.getAsLong();
        });
    return resolve(ctx, userId, workDate, companyId);
  }

  private RequestContext resolve(Context ctx, long userId, LocalDate workDate, long companyId) {
    Set<String> permissions = access.permissions(userId, companyId)
        .orElseThrow(() -> new ForbiddenException("COMPANY_ACCESS_DENIED",
            "No access to company " + companyId));
    if (companyId == SystemActor.COMPANY_ID) {
      if (!RequestContexts.allowsSystemCompany(ctx)) {
        throw new ForbiddenException("SYSTEM_COMPANY",
            "The SYSTEM company reaches only users, access, companies and install-wide schedules; choose a working company");
      }
      permissions = permissions.stream().filter(systemCompanyPermissions::contains)
          .collect(Collectors.toUnmodifiableSet());
    }
    Language language = access.language(userId, companyId).orElse(Language.DEFAULT);
    CompanyAccess.Zones zones = access.zones(userId, companyId)
        .orElse(new CompanyAccess.Zones(ZoneOffset.UTC, ZoneOffset.UTC));
    return new RequestContext(RequestContexts.requestId(ctx), userId, companyId, permissions, language,
        zones.company(), zones.user(), LocalDate.ofInstant(clock.instant(), zones.company()), workDate);
  }

  private static Optional<Long> requestedCompany(Context ctx) {
    String raw = ctx.header(COMPANY_HEADER);
    if (raw == null) {
      return Optional.empty();
    }
    try {
      long id = Long.parseLong(raw.trim());
      if (id > 0) {
        return Optional.of(id);
      }
    } catch (NumberFormatException ignored) {
      // reported below
    }
    throw new BadRequestException("INVALID_COMPANY_ID", COMPANY_HEADER + " must be a company id");
  }

  /**
   * The bearer token, or empty if no Authorization header was sent. Throws 401
   * if the header is present but malformed. Also used by logout to find the
   * session to revoke.
   */
  public static Optional<String> bearerToken(Context ctx) {
    String header = ctx.header(HEADER);
    if (header == null) {
      return Optional.empty();
    }
    if (header.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
      String token = header.substring(SCHEME.length()).trim();
      if (!token.isEmpty()) {
        return Optional.of(token);
      }
    }
    throw new UnauthenticatedException("AUTH_HEADER_INVALID", "Authorization header must be 'Bearer <token>'");
  }
}
