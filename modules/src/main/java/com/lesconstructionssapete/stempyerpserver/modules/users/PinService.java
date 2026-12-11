package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository.ApproverCandidate;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository.Credential;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi.RoleGrant;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi.Approver;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindApproverOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindCredentialOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindRoleGrantsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SetPinOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.UpgradeHashOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.LoginThrottle;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;

/**
 * ORCHESTRATOR for users' PINs (docs/ARCHITECTURE.md §32.7): 4 to 8 digits,
 * hashed as passwords are, set by the user themselves, used to approve
 * what is above someone else's limit (and later to switch cashiers at a
 * register, §33.3).
 *
 * <p>
 * Checking an approver's PIN counts like a login: after too many failures for
 * the same user number, 429 LOGIN_RATE_LIMITED for a while, so a PIN of a few
 * digits can't be guessed through a save. Every failure (unknown user, no
 * PIN, wrong PIN, disabled, not a member of the company) looks the same, and
 * an unknown user still costs one hash.
 */
public class PinService {

  /** 4 to 8 digits. */
  static final Pattern PIN = Pattern.compile("[0-9]{4,8}");

  private final UnitOfWorkFactory uowFactory;
  private final PasswordHasher hasher;
  private final LoginThrottle throttle;
  private final Clock clock;
  private final String dummyHash;
  private final FindCredentialOperation findCredential;
  private final SetPinOperation setPin;
  private final FindApproverOperation findApprover;
  private final FindRoleGrantsOperation findRoleGrants;
  private final UpgradeHashOperation upgradeHash;

  public PinService(UnitOfWorkFactory uowFactory, PasswordHasher hasher, LoginThrottle throttle, Clock clock,
      FindCredentialOperation findCredential, SetPinOperation setPin, FindApproverOperation findApprover,
      FindRoleGrantsOperation findRoleGrants, UpgradeHashOperation upgradeHash) {
    this.uowFactory = uowFactory;
    this.hasher = hasher;
    this.throttle = throttle;
    this.clock = clock;
    this.dummyHash = hasher.hash("0000".toCharArray());
    this.findCredential = findCredential;
    this.setPin = setPin;
    this.findApprover = findApprover;
    this.findRoleGrants = findRoleGrants;
    this.upgradeHash = upgradeHash;
  }

  /**
   * PUT /auth/me/pin {"currentPassword", "pin"}: the caller sets their PIN,
   * or clears it with "pin": null. The password is checked (and throttled) as
   * for a password change; 422 currentPassword WRONG_PASSWORD, pin
   * INVALID_FORMAT. The hashes run outside any transaction.
   */
  public void setOwnPin(long userId, String requestId, JsonNode body) {
    if (body == null || !body.isObject()) {
      throw new ValidationFailedException("The request body must be a JSON object");
    }
    var v = Validation.check();
    body.fieldNames().forEachRemaining(f -> {
      if (!f.equals("currentPassword") && !f.equals("pin")) {
        v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    });
    JsonNode passwordNode = body.get("currentPassword");
    char[] current = passwordNode != null && passwordNode.isTextual() ? passwordNode.textValue().toCharArray()
        : new char[0];
    JsonNode pinNode = body.get("pin");
    String pin = pinNode != null && pinNode.isTextual() ? pinNode.textValue() : null;
    try {
      v.required("currentPassword", current).lengthBetween("currentPassword", current, 1,
          AuthService.MAX_PASSWORD_LENGTH);
      if (pinNode == null) {
        v.add("pin", "REQUIRED", "is required: 4 to 8 digits, or null to remove it");
      } else if (!pinNode.isNull() && (pin == null || !PIN.matcher(pin).matches())) {
        v.add("pin", "INVALID_FORMAT", "must be 4 to 8 digits, or null to remove it");
      }
      v.throwIfInvalid();
      String throttleKey = "password-change|" + userId;
      throttle.checkAllowed(throttleKey);
      Optional<Credential> credential = uowFactory.executeReadOnly(uow -> findCredential.execute(uow, userId));
      boolean matches = credential.filter(Credential::isEnabled)
          .map(c -> hasher.verify(current, c.passwordHash())).orElse(false); // no connection held here
      if (!matches) {
        throttle.recordFailure(throttleKey);
        throw ValidationFailedException.field("currentPassword", "WRONG_PASSWORD", "is not your current password");
      }
      throttle.recordSuccess(throttleKey);
      String hash = pin == null ? null : hasher.hash(pin.toCharArray());
      uowFactory.run(uow -> setPin.execute(uow, new SetPinOperation.Input(userId, hash, requestId,
          clock.instant())));
    } finally {
      PasswordHasher.wipe(current);
    }
  }

  /**
   * The approver with this user number and PIN in the company, in the
   * caller's transaction; empty when anything is wrong (counted as a failure).
   * Holds the caller's connection for one hash: approvals are rare. One more,
   * once, when the stored hash needs upgrading (PasswordHasher.needsRehash).
   *
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.RateLimitedException
   *         after too many failures for this user number
   */
  public Optional<Approver> approver(UnitOfWork uow, long companyId, String userNo, String pin) {
    String key = "pin|" + userNo.toLowerCase(Locale.ROOT);
    throttle.checkAllowed(key);
    Optional<ApproverCandidate> candidate = findApprover.execute(uow,
        new FindApproverOperation.Input(userNo, companyId));
    char[] chars = pin.toCharArray();
    boolean matches;
    try {
      matches = hasher.verify(chars, candidate.map(ApproverCandidate::pinHash).filter(h -> h != null)
          .orElse(dummyHash));
    } finally {
      PasswordHasher.wipe(chars);
    }
    if (candidate.isEmpty() || candidate.get().pinHash() == null || !matches || !candidate.get().active()
        || !PIN.matcher(pin).matches()) {
      throttle.recordFailure(key);
      return Optional.empty();
    }
    throttle.recordSuccess(key);
    ApproverCandidate c = candidate.get();
    if (hasher.needsRehash(c.pinHash())) { // a weaker setting than today's: hash again while the PIN is known
      char[] again = pin.toCharArray();
      try {
        upgradeHash.execute(uow, new UpgradeHashOperation.Input(UpgradeHashOperation.Secret.PIN, c.id(),
            c.pinHash(), hasher.hash(again)));
      } finally {
        PasswordHasher.wipe(again);
      }
    }
    return Optional.of(new Approver(c.id(), c.userNo(), c.name()));
  }

  /** A user's enabled roles in a company. */
  public List<RoleGrant> roles(UnitOfWork uow, long companyId, long userId) {
    return findRoleGrants.execute(uow, new FindRoleGrantsOperation.Input(userId, companyId));
  }
}
