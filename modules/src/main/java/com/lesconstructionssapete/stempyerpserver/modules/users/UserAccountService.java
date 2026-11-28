package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository.StoredUser;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.CreateUserOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindUserAccountOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.LoadUserGrantsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.LockAccessOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SetPasswordOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SnapshotAccessOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.UpdateUserOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.CachedCompanyAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR for user accounts (docs/ARCHITECTURE.md §16.15): create,
 * rename, enable / disable, set a password. Reads go through the generic
 * entity routes. Accounts are install-wide; the permission is checked in the
 * request's company, and changing an existing account also needs
 * AccessChecks.requireCanManageAccount in every company the account belongs
 * to.
 *
 * A new account has no password and no company: set one
 * (POST /access/users/{id}/password) and give it access
 * (PUT /access/members/{id}) before it can log in.
 */
public class UserAccountService {

  public static final String READ = "users.user.read";
  public static final String MANAGE = "users.user.manage";

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final PasswordHasher hasher;
  private final CachedCompanyAccess cache;
  private final Clock clock;
  private final LockAccessOperation lock;
  private final SnapshotAccessOperation snapshot;
  private final LoadUserGrantsOperation loadGrants;
  private final FindUserAccountOperation findUser;
  private final CreateUserOperation createUser;
  private final UpdateUserOperation updateUser;
  private final SetPasswordOperation setPassword;

  public UserAccountService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, PasswordHasher hasher,
      CachedCompanyAccess cache, Clock clock, LockAccessOperation lock, SnapshotAccessOperation snapshot,
      LoadUserGrantsOperation loadGrants, FindUserAccountOperation findUser, CreateUserOperation createUser,
      UpdateUserOperation updateUser, SetPasswordOperation setPassword) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.hasher = hasher;
    this.cache = cache;
    this.clock = clock;
    this.lock = lock;
    this.snapshot = snapshot;
    this.loadGrants = loadGrants;
    this.findUser = findUser;
    this.createUser = createUser;
    this.updateUser = updateUser;
    this.setPassword = setPassword;
  }

  /** Returns the new account's id. */
  public long create(RequestContext rc, JsonNode body) {
    permissions.require(rc, MANAGE);
    AccessForms.UserResult form = AccessForms.user(body, null);
    Instant now = clock.instant();
    return uowFactory.execute(uow -> createUser.execute(uow,
        new CreateUserOperation.Input(form.fields(), rc.userId(), rc.requestId(), now)));
  }

  /** Name and isEnabled; disabling ends the user's sessions. */
  public void update(RequestContext rc, long id, JsonNode body) {
    permissions.require(rc, MANAGE);
    Instant now = clock.instant();
    uowFactory.run(uow -> {
      lock.execute(uow, null);
      StoredUser current = find(uow, id);
      AccessForms.UserResult form = AccessForms.user(body, current.fields());
      Checked checked = requireCanManage(uow, rc, id);
      updateUser.execute(uow, new UpdateUserOperation.Input(id, form.version(), form.fields(), rc.userId(),
          rc.requestId(), now));
      AccessChecks.requireManagerRemains(checked.before(),
          snapshot.execute(uow, new SnapshotAccessOperation.Input(checked.companies())));
    });
    cache.invalidateUser(id);
  }

  /** {"password": "..."}: replaces the user's password and ends their sessions. */
  public void setPassword(RequestContext rc, long id, JsonNode body) {
    permissions.require(rc, MANAGE);
    char[] password = password(body);
    try {
      String hash = hasher.hash(password); // before the transaction, like login
      Instant now = clock.instant();
      uowFactory.run(uow -> {
        StoredUser user = find(uow, id);
        requireCanManage(uow, rc, id);
        setPassword.execute(uow, new SetPasswordOperation.Input(user.fields().userNo(), hash, rc.userId(),
            rc.requestId(), now));
      });
    } finally {
      PasswordHasher.wipe(password);
    }
    cache.invalidateUser(id);
  }

  /** The companies the account belongs to (plus the request's), and who could do what there before the change. */
  private record Checked(Set<Long> companies, AccessSnapshot before) {
  }

  private Checked requireCanManage(UnitOfWork uow, RequestContext rc, long id) {
    Map<Long, Set<String>> grants = loadGrants.execute(uow, id);
    Set<Long> companies = new TreeSet<>(grants.keySet());
    companies.add(rc.companyId());
    AccessSnapshot before = snapshot.execute(uow, new SnapshotAccessOperation.Input(companies));
    AccessChecks.requireCanManageAccount(grants, before, rc.userId());
    return new Checked(companies, before);
  }

  private StoredUser find(UnitOfWork uow, long id) {
    return findUser.execute(uow, id)
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "User " + id + " not found"));
  }

  private static char[] password(JsonNode body) {
    if (body == null || !body.isObject()) {
      throw new ValidationFailedException("The request body must be a JSON object");
    }
    var v = Validation.check();
    body.fieldNames().forEachRemaining(f -> {
      if (!f.equals("password")) {
        v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    });
    JsonNode n = body.get("password");
    if (n != null && !n.isNull() && !n.isTextual()) {
      v.add("password", "INVALID_TYPE", "must be a string");
    }
    char[] password = n != null && n.isTextual() ? n.textValue().toCharArray() : new char[0];
    v.lengthBetween("password", password, AuthService.MIN_PASSWORD_LENGTH, AuthService.MAX_PASSWORD_LENGTH);
    if (!v.isValid()) {
      PasswordHasher.wipe(password);
      v.throwIfInvalid();
    }
    return password;
  }
}
