package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.AccessRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.OverrideEffect;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository.RoleRef;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository.StoredUser;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Sets a user's access to one company: the membership's enabled flag, their
 * roles and their overrides, each replaced whole when given. A user who isn't
 * a member yet becomes one (enabled unless told otherwise); a membership that
 * ends up enabled becomes the user's default company if they had none.
 *
 * Audited (entity "user", in that company), only for what changed:
 * MEMBERSHIP_GRANTED / MEMBERSHIP_REVOKED, ROLE_ASSIGNED / ROLE_REVOKED (one
 * per role), OVERRIDES_CHANGED (permission -> old and new effect, null: none).
 */
public class UpdateMemberOperation implements Operation<UpdateMemberOperation.Input, Void> {

  /**
   * @param isEnabled null: unchanged (true for a new membership)
   * @param roles     role codes; null: unchanged
   * @param overrides permission -> GRANT or DENY; null: unchanged
   */
  public record Input(long companyId, long userId, Boolean isEnabled, Set<String> roles,
      Map<String, OverrideEffect> overrides, long actingUserId, String requestId, Instant now) {
  }

  private final UserAccountRepository accounts;
  private final AccessRepository access;
  private final RoleRepository roleRepository;
  private final AuditLog audit;

  public UpdateMemberOperation(UserAccountRepository accounts, AccessRepository access, RoleRepository roles,
      AuditLog audit) {
    this.accounts = accounts;
    this.access = access;
    this.roleRepository = roles;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    StoredUser user = accounts.findAccount(uow, in.userId())
        .orElseThrow(() -> new ResourceNotFoundException("USER_NOT_FOUND", "No user " + in.userId())
            .param("user", in.userId()));
    if (SystemActor.USER_NO.equalsIgnoreCase(user.fields().userNo())) {
      throw ValidationFailedException.field("userId", "RESERVED_USER", "the server's own user has every permission");
    }
    List<RoleRef> wanted = in.roles() == null ? null : resolveRoles(uow, in.companyId(), in.roles());

    Optional<Boolean> membership = access.membership(uow, in.userId(), in.companyId());
    boolean wasEnabled = membership.orElse(false);
    boolean enabled = in.isEnabled() != null ? in.isEnabled() : membership.orElse(true);
    if (membership.isEmpty()) {
      access.grantMembership(uow, in.userId(), in.companyId(), in.actingUserId(), in.now());
    }
    if (membership.isEmpty() ? !enabled : wasEnabled != enabled) {
      access.setMembershipEnabled(uow, in.userId(), in.companyId(), enabled);
    }
    if (enabled) {
      access.setDefaultCompanyIfMissing(uow, in.userId(), in.companyId());
    }
    if (enabled != wasEnabled) {
      record(uow, in, enabled ? "MEMBERSHIP_GRANTED" : "MEMBERSHIP_REVOKED",
          Map.of("enabled", new FieldChange(membership.orElse(null), enabled)));
    }

    if (wanted != null) {
      Map<String, RoleRef> current = access.roles(uow, in.userId(), in.companyId()).stream()
          .collect(Collectors.toMap(RoleRef::code, r -> r));
      Set<String> wantedCodes = wanted.stream().map(RoleRef::code).collect(Collectors.toSet());
      for (RoleRef r : current.values()) {
        if (!wantedCodes.contains(r.code())) {
          access.revokeRole(uow, in.userId(), in.companyId(), r.id());
          record(uow, in, "ROLE_REVOKED", Map.of("role", new FieldChange(r.code(), null)));
        }
      }
      for (RoleRef r : wanted) {
        if (!current.containsKey(r.code())) {
          access.assignRole(uow, in.userId(), in.companyId(), r.id(), in.actingUserId(), in.now());
          record(uow, in, "ROLE_ASSIGNED", Map.of("role", new FieldChange(null, r.code())));
        }
      }
    }

    if (in.overrides() != null) {
      Map<String, OverrideEffect> current = access.overrideEffects(uow, in.userId(), in.companyId());
      Map<String, FieldChange> changes = new LinkedHashMap<>();
      Set<String> names = new TreeSet<>(current.keySet());
      names.addAll(in.overrides().keySet());
      for (String p : names) {
        OverrideEffect before = current.get(p);
        OverrideEffect after = in.overrides().get(p);
        if (after == null) {
          access.removeOverride(uow, in.userId(), in.companyId(), p);
        } else if (after != before) {
          access.setOverride(uow, in.userId(), in.companyId(), p, after, in.actingUserId(), in.now());
        }
        if (!Objects.equals(before, after)) {
          changes.put(p, new FieldChange(before, after));
        }
      }
      if (!changes.isEmpty()) {
        record(uow, in, "OVERRIDES_CHANGED", changes);
      }
    }
    return null;
  }

  /** 422 on roles: every code must name a live role of the company. */
  private List<RoleRef> resolveRoles(UnitOfWork uow, long companyId, Set<String> codes) {
    List<RoleRef> found = roleRepository.findByCodes(uow, companyId, codes);
    Set<String> missing = new TreeSet<>(codes);
    found.forEach(r -> missing.remove(r.code()));
    if (!missing.isEmpty()) {
      throw ValidationFailedException.field("roles", "ROLE_NOT_FOUND", "no role with code " + String.join(", ", missing),
          Validation.params("role", String.join(", ", missing)));
    }
    return found;
  }

  private void record(UnitOfWork uow, Input in, String action, Map<String, FieldChange> changes) {
    audit.record(uow, new AuditEntry(User.DEF.name(), in.userId(), in.companyId(), action, in.actingUserId(),
        in.requestId(), in.now(), changes));
  }
}
