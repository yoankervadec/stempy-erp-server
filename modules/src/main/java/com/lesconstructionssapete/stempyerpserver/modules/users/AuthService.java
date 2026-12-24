package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository.SessionEnd;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository.Credential;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository.LoginCandidate;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.CompanySummary;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.LoginRequest;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.LoginResponse;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.MeResponse;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.SessionResponse;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.UserProfile;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ChangeOwnPasswordOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.CreateSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindCredentialOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindLoginCandidateOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindSessionExpiryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.GetUserProfileOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ListUserCompaniesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ListUserCompaniesOperation.UserCompanies;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ResolveLanguageOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.RevokeSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SetLanguageOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SetPasswordOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SetTimeZoneOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SetWorkDateOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.UpgradeHashOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ForbiddenException;
import com.lesconstructionssapete.stempyerpserver.platform.error.UnauthenticatedException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.security.CachedCompanyAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.CompanyAccess.Zones;
import com.lesconstructionssapete.stempyerpserver.platform.security.LoginThrottle;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.shared.TimeZones;

/**
 * ORCHESTRATOR for login, logout, "who am I" and password changes (by the
 * CLI, and by users themselves).
 *
 * The clock must tick in whole seconds, what a MySQL DATETIME column stores
 * (UsersModule sets that up).
 *
 * Login runs in two short transactions with the slow password check between
 * them, so a burst of logins can't tie up the connection pool for ~0.3s each.
 */
public class AuthService {

  public static final int MIN_PASSWORD_LENGTH = 8;
  public static final int MAX_PASSWORD_LENGTH = 256;
  private static final int MAX_USER_NO_LENGTH = 50; // users.user_no VARCHAR(50)

  private final UnitOfWorkFactory uowFactory;
  private final AuthSettings settings;
  private final PasswordHasher hasher;
  private final CredentialVerifier verifier;
  private final LoginThrottle throttle;
  private final Clock clock;
  private final FindLoginCandidateOperation findLoginCandidate;
  private final CreateSessionOperation createSession;
  private final RevokeSessionOperation revokeSession;
  private final SetPasswordOperation setPassword;
  private final GetUserProfileOperation getProfile;
  private final ListUserCompaniesOperation listCompanies;
  private final ResolveLanguageOperation resolveLanguage;
  private final SetLanguageOperation setLanguage;
  private final CachedCompanyAccess companyAccess;
  private final FindCredentialOperation findCredential;
  private final ChangeOwnPasswordOperation changeOwnPassword;
  private final SetTimeZoneOperation setTimeZone;
  private final SetWorkDateOperation setWorkDate;
  private final UpgradeHashOperation upgradeHash;
  private final FindSessionExpiryOperation findSessionExpiry;
  private final StoreAccountHints storeAccounts;

  public AuthService(UnitOfWorkFactory uowFactory, AuthSettings settings, PasswordHasher hasher,
      CredentialVerifier verifier, LoginThrottle throttle, Clock clock,
      FindLoginCandidateOperation findLoginCandidate, CreateSessionOperation createSession,
      RevokeSessionOperation revokeSession, SetPasswordOperation setPassword, GetUserProfileOperation getProfile,
      ListUserCompaniesOperation listCompanies, ResolveLanguageOperation resolveLanguage,
      SetLanguageOperation setLanguage, CachedCompanyAccess companyAccess, FindCredentialOperation findCredential,
      ChangeOwnPasswordOperation changeOwnPassword, SetTimeZoneOperation setTimeZone,
      SetWorkDateOperation setWorkDate, UpgradeHashOperation upgradeHash,
      FindSessionExpiryOperation findSessionExpiry, StoreAccountHints storeAccounts) {
    this.uowFactory = uowFactory;
    this.settings = settings;
    this.hasher = hasher;
    this.verifier = verifier;
    this.throttle = throttle;
    this.clock = clock;
    this.findLoginCandidate = findLoginCandidate;
    this.createSession = createSession;
    this.revokeSession = revokeSession;
    this.setPassword = setPassword;
    this.getProfile = getProfile;
    this.listCompanies = listCompanies;
    this.resolveLanguage = resolveLanguage;
    this.setLanguage = setLanguage;
    this.companyAccess = companyAccess;
    this.findCredential = findCredential;
    this.changeOwnPassword = changeOwnPassword;
    this.setTimeZone = setTimeZone;
    this.setWorkDate = setWorkDate;
    this.upgradeHash = upgradeHash;
    this.findSessionExpiry = findSessionExpiry;
    this.storeAccounts = storeAccounts;
  }

  /** The companies the user may work in, those where they are a store account marked (§36.6). */
  private UserCompanies companies(UnitOfWork uow, long userId) {
    UserCompanies found = listCompanies.execute(uow, userId);
    return new UserCompanies(storeAccounts.mark(uow, userId, found.companies()), found.defaultCompanyId());
  }

  public LoginResponse login(LoginRequest request, String clientIp, String userAgent) {
    String userNo = trimmed(request.userNo());
    Validation.check()
        .required("userNo", userNo).maxLength("userNo", userNo, MAX_USER_NO_LENGTH)
        .required("password", request.password()).maxLength("password", request.password(), MAX_PASSWORD_LENGTH)
        .throwIfInvalid();
    String throttleKey = userNo.toLowerCase(Locale.ROOT) + "|" + clientIp;
    throttle.reserve(throttleKey); // counted before the check, so parallel guesses stop at the limit

    UserProfile user;
    LoginCandidate found;
    String upgraded;
    char[] password = request.password().toCharArray();
    try {
      Optional<LoginCandidate> candidate = uowFactory.executeReadOnly(uow -> findLoginCandidate.execute(uow, userNo));
      user = verifier.verify(candidate, password); // no connection held here
      found = candidate.orElseThrow();
      // A hash made with a weaker setting than today's: hash again now, while the password is known.
      upgraded = hasher.needsRehash(found.passwordHash()) ? hasher.hash(password) : null;
    } finally {
      PasswordHasher.wipe(password);
    }
    throttle.recordSuccess(throttleKey);

    Instant now = now();
    record Started(CreateSessionOperation.Created session, UserCompanies companies, Language language) {
    }
    Started started = uowFactory.execute(uow -> {
      if (upgraded != null) {
        upgradeHash.execute(uow, new UpgradeHashOperation.Input(found.credentialId(), found.passwordHash(),
            upgraded));
      }
      var session = createSession.execute(uow, new CreateSessionOperation.Input(user, now, clientIp, userAgent));
      UserCompanies companies = companies(uow, user.id());
      Language language = resolveLanguage.execute(uow,
          new ResolveLanguageOperation.Input(user.id(), companies.defaultCompanyId())).orElse(Language.DEFAULT);
      return new Started(session, companies, language);
    });
    return new LoginResponse(started.session().token(), started.session().expiresAt(),
        settings.idleTimeout().toSeconds(), user, started.companies().companies(),
        started.companies().defaultCompanyId(), started.language().code());
  }

  /**
   * GET /auth/session: the login answer without the token, for the caller's
   * live session (the filter has checked it). For a client that kept its
   * token across a restart; also lists a company added since the sign-in.
   * Reads only: it doesn't extend the session beyond what any request does.
   *
   * @param token the caller's session
   * @param pos   whether it is a POS session: its idle timeout is the POS one
   *              (a till's account session has none, §37.8)
   */
  public SessionResponse session(long userId, String token, boolean pos) {
    record Loaded(Optional<UserProfile> user, Optional<SessionEnd> end, UserCompanies companies,
        Language language) {
    }
    Loaded loaded = uowFactory.executeReadOnly(uow -> {
      UserCompanies companies = companies(uow, userId);
      return new Loaded(getProfile.execute(uow, userId),
          findSessionExpiry.execute(uow, new FindSessionExpiryOperation.Input(token)), companies,
          resolveLanguage.execute(uow, new ResolveLanguageOperation.Input(userId, companies.defaultCompanyId()))
              .orElse(Language.DEFAULT));
    });
    if (loaded.user().isEmpty() || loaded.end().isEmpty()) { // ended since the filter looked
      throw new UnauthenticatedException("SESSION_INVALID", "The session is invalid or has expired");
    }
    SessionEnd end = loaded.end().get();
    Long idleSeconds = end.till() ? null
        : Long.valueOf((pos ? settings.posIdleTimeout() : settings.idleTimeout()).toSeconds());
    return new SessionResponse(end.expiresAt(), idleSeconds, loaded.user().get(),
        loaded.companies().companies(), loaded.companies().defaultCompanyId(), loaded.language().code());
  }

  /** Ends the session, and an account session's POS sessions; logging out twice is harmless. */
  public void logout(String token) {
    uowFactory.execute(uow -> revokeSession.execute(uow, new RevokeSessionOperation.Input(token, now())));
  }

  /**
   * The caller, the request's company and their permissions in it, the
   * language and time zone in effect, the company's today and the session's
   * work date (§23.15 C13).
   */
  public MeResponse profile(RequestContext rc) {
    record Loaded(Optional<UserProfile> user, UserCompanies companies) {
    }
    Loaded loaded = uowFactory.executeReadOnly(
        uow -> new Loaded(getProfile.execute(uow, rc.userId()), companies(uow, rc.userId())));
    UserProfile user = loaded.user()
        .orElseThrow(() -> new UnauthenticatedException("SESSION_INVALID", "The session is invalid or has expired"));
    CompanySummary company = loaded.companies().companies().stream()
        .filter(c -> c.id() == rc.companyId()).findFirst()
        .orElseThrow(() -> new ForbiddenException("COMPANY_ACCESS_DENIED", "No access to company " + rc.companyId()));
    return new MeResponse(user, company, new TreeSet<>(rc.permissions()), rc.language().code(), rc.zone().getId(),
        rc.today(), rc.chosenWorkDate());
  }

  /**
   * PATCH /auth/me, any of: {"language": "fr" | "en" | null} (null: each
   * company's default), {"timeZone": "America/Vancouver" | null} (null: each
   * company's), {"workDate": "2026-11-30" | null} (this session only; null:
   * today). At least one; all checked before any is saved. Answers like GET
   * /auth/me, with what is now in effect.
   *
   * @param token the caller's session, whose work date this sets
   */
  public MeResponse updateProfile(RequestContext rc, String token, JsonNode body) {
    if (body == null || !body.isObject()) {
      throw new ValidationFailedException("The request body must be a JSON object");
    }
    var v = Validation.check();
    Optional<Language> language = null;
    Optional<String> timeZone = null;
    Optional<LocalDate> workDate = null;
    for (Map.Entry<String, JsonNode> e : body.properties()) {
      JsonNode value = e.getValue();
      switch (e.getKey()) {
        case "language" -> {
          Optional<Language> parsed = value.isTextual() ? Language.fromCode(value.asText()) : Optional.empty();
          if (value.isNull()) {
            language = Optional.empty();
          } else if (parsed.isEmpty() || !value.asText().strip().equalsIgnoreCase(parsed.get().code())) {
            v.add("language", "INVALID_VALUE", "must be one of " + languageCodes() + ", or null");
          } else {
            language = parsed;
          }
        }
        case "timeZone" -> {
          if (value.isNull()) {
            timeZone = Optional.empty();
          } else if (!value.isTextual() || !TimeZones.isRegion(value.asText())) {
            v.add("timeZone", "UNKNOWN_TIME_ZONE", "isn't a time zone region such as America/Toronto, or null");
          } else {
            timeZone = Optional.of(value.asText());
          }
        }
        case "workDate" -> {
          if (value.isNull()) {
            workDate = Optional.empty();
          } else {
            try {
              workDate = Optional.of(LocalDate.parse(value.isTextual() ? value.asText() : "?"));
            } catch (DateTimeParseException ex) {
              v.add("workDate", "INVALID_VALUE", "must be a date such as 2026-11-30, or null");
            }
          }
        }
        default -> v.add(e.getKey(), "UNKNOWN_FIELD", "is not a field you can change here");
      }
    }
    if (body.isEmpty()) {
      v.add("language", "REQUIRED", "is required: give language, timeZone or workDate");
    }
    v.throwIfInvalid();
    Optional<Language> chosenLanguage = language;
    Optional<String> chosenZone = timeZone;
    Optional<LocalDate> chosenWorkDate = workDate;
    Instant now = now();
    uowFactory.run(uow -> {
      if (chosenLanguage != null) {
        setLanguage.execute(uow, new SetLanguageOperation.Input(rc.userId(), chosenLanguage.orElse(null),
            rc.requestId(), now));
      }
      if (chosenZone != null) {
        setTimeZone.execute(uow, new SetTimeZoneOperation.Input(rc.userId(), chosenZone.orElse(null),
            rc.requestId(), now));
      }
      if (chosenWorkDate != null) {
        setWorkDate.execute(uow, new SetWorkDateOperation.Input(token, chosenWorkDate.orElse(null)));
      }
    });
    companyAccess.invalidateUser(rc.userId());
    // what is now in effect, as the next request will see it
    Language effective = companyAccess.language(rc.userId(), rc.companyId()).orElse(Language.DEFAULT);
    Zones zones = companyAccess.zones(rc.userId(), rc.companyId()).orElse(new Zones(rc.companyZone(), rc.zone()));
    return profile(new RequestContext(rc.requestId(), rc.userId(), rc.companyId(), rc.permissions(), effective,
        zones.company(), zones.user(), LocalDate.ofInstant(now, zones.company()),
        chosenWorkDate == null ? rc.chosenWorkDate() : chosenWorkDate.orElse(null)));
  }

  private static String languageCodes() {
    StringBuilder out = new StringBuilder();
    for (Language l : Language.values()) {
      out.append(out.isEmpty() ? "" : ", ").append(l.code());
    }
    return out.toString();
  }

  public void setPassword(String userNo, char[] password) {
    String trimmedUserNo = trimmed(userNo);
    try {
      Validation.check()
          .required("userNo", trimmedUserNo)
          .lengthBetween("password", password, MIN_PASSWORD_LENGTH, MAX_PASSWORD_LENGTH)
          .throwIfInvalid();
      String hash = hasher.hash(password); // before the transaction, like login
      // From the command line: done as SYSTEM, no request.
      uowFactory.execute(uow -> setPassword.execute(uow,
          new SetPasswordOperation.Input(trimmedUserNo, hash, SystemActor.USER_ID, null, now())));
    } finally {
      PasswordHasher.wipe(password);
    }
  }

  /**
   * POST /auth/me/password {"currentPassword", "newPassword"}: the caller
   * changes their own password. Ends their other sessions; this one stays
   * open. A wrong current password is 422 on currentPassword, and counts like
   * a failed login (per user, whatever the address): after too many, 429
   * LOGIN_RATE_LIMITED, so a stolen session can't be used to guess the
   * password. Both hashes run outside any transaction, like login.
   *
   * @param token the session making the change
   */
  public void changeOwnPassword(long userId, String token, String requestId, JsonNode body) {
    if (body == null || !body.isObject()) {
      throw new ValidationFailedException("The request body must be a JSON object");
    }
    var v = Validation.check();
    body.fieldNames().forEachRemaining(f -> {
      if (!f.equals("currentPassword") && !f.equals("newPassword")) {
        v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    });
    char[] current = chars(v, body, "currentPassword");
    char[] next = chars(v, body, "newPassword");
    try {
      v.required("currentPassword", current).lengthBetween("currentPassword", current, 1, MAX_PASSWORD_LENGTH)
          .lengthBetween("newPassword", next, MIN_PASSWORD_LENGTH, MAX_PASSWORD_LENGTH)
          .throwIfInvalid();
      String throttleKey = "password-change|" + userId;
      throttle.reserve(throttleKey);

      Optional<Credential> credential = uowFactory.executeReadOnly(uow -> findCredential.execute(uow, userId));
      boolean matches = credential.filter(Credential::isEnabled)
          .map(c -> hasher.verify(current, c.passwordHash())).orElse(false); // no connection held here
      if (!matches) {
        throw ValidationFailedException.field("currentPassword", "WRONG_PASSWORD", "is not your current password");
      }
      throttle.recordSuccess(throttleKey);
      if (hasher.verify(next, credential.get().passwordHash())) {
        throw ValidationFailedException.field("newPassword", "SAME_PASSWORD", "must differ from the current one");
      }
      String hash = hasher.hash(next);
      long credentialId = credential.get().id();
      uowFactory.run(uow -> changeOwnPassword.execute(uow, new ChangeOwnPasswordOperation.Input(userId,
          credentialId, hash, SessionTokens.hash(token), requestId, now())));
    } finally {
      PasswordHasher.wipe(current);
      PasswordHasher.wipe(next);
    }
  }

  /** The field's text as a char[] (empty if missing); INVALID_TYPE unless a string. */
  private static char[] chars(Validation v, JsonNode body, String field) {
    JsonNode n = body.get(field);
    if (n != null && !n.isNull() && !n.isTextual()) {
      v.add(field, "INVALID_TYPE", "must be a string");
    }
    return n != null && n.isTextual() ? n.textValue().toCharArray() : new char[0];
  }

  private static String trimmed(String s) {
    return s == null ? null : s.trim();
  }

  private Instant now() {
    return clock.instant();
  }
}
