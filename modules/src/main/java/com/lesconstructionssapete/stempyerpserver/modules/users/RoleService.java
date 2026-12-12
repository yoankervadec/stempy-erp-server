package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.PermissionView;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.RolePermissions;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.CreateRoleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindRoleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindRoleOperation.RoleDetails;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.LockAccessOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SnapshotAccessOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.UpdateRoleOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.security.CachedCompanyAccess;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupReferences;

/**
 * ORCHESTRATOR for the request's company's roles (docs/ARCHITECTURE.md
 * §16.15, docs/ARCHITECTURE.md §16.2): create and change them, with their
 * permissions. Reads go through the generic entity routes, except a role's
 * permissions (rows, not fields). Another company's roles are out of reach,
 * even one with the same code.
 *
 * A change may only add permissions the acting user holds in the company
 * (allPermissions: every declared one), may not give the acting user anything
 * new there, and may not leave the company without an access manager
 * (AccessChecks). Every change clears the whole permission cache: any member
 * may hold the role.
 */
public class RoleService {

  public static final String READ = "users.role.read";
  public static final String MANAGE = "users.role.manage";

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final PermissionRegistry registry;
  private final EntityRegistry entities;
  private final CachedCompanyAccess cache;
  private final Clock clock;
  private final LockAccessOperation lock;
  private final SnapshotAccessOperation snapshot;
  private final FindRoleOperation findRole;
  private final CreateRoleOperation createRole;
  private final UpdateRoleOperation updateRole;

  public RoleService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, PermissionRegistry registry,
      EntityRegistry entities, CachedCompanyAccess cache, Clock clock, LockAccessOperation lock, SnapshotAccessOperation snapshot,
      FindRoleOperation findRole, CreateRoleOperation createRole, UpdateRoleOperation updateRole) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.registry = registry;
    this.entities = entities;
    this.cache = cache;
    this.clock = clock;
    this.lock = lock;
    this.snapshot = snapshot;
    this.findRole = findRole;
    this.createRole = createRole;
    this.updateRole = updateRole;
  }

  /** Every declared back-office permission, by name: what roles and overrides can name (not pos.*). */
  public List<PermissionView> declaredPermissions(RequestContext rc) {
    if (!permissions.has(rc, READ)) {
      permissions.require(rc, MembershipService.READ);
    }
    return registry.all().stream()
        .filter(p -> !PermissionRegistry.isPos(p.name()))
        .map(p -> view(p.name(), p.description(), true))
        .sorted(Comparator.comparing(PermissionView::name))
        .toList();
  }

  private PermissionView view(String name, String description, boolean declared) {
    boolean field = PermissionRegistry.isFieldPermission(name);
    return new PermissionView(name, description, declared, PermissionRegistry.group(name), field,
        field ? entities.fieldsWithPermission(name) : List.of());
  }

  /** What the role gives; stored names no module declares any more are listed with declared false. */
  public RolePermissions rolePermissions(RequestContext rc, long id) {
    permissions.require(rc, READ);
    RoleDetails role = uowFactory.executeReadOnly(uow -> findRole.execute(uow,
        new FindRoleOperation.Input(rc.companyId(), id))).orElseThrow(() -> notFound(id));
    List<PermissionView> list = role.permissions().stream()
        .map(name -> registry.all().stream().filter(p -> p.name().equals(name)).findFirst()
            .map(p -> view(name, p.description(), true))
            .orElse(view(name, null, false)))
        .toList();
    return new RolePermissions(role.role().id(), role.role().fields().code(), role.role().version(),
        role.role().fields().allPermissions(), list);
  }

  /** Returns the new role's id. */
  public long create(RequestContext rc, JsonNode body) {
    permissions.require(rc, MANAGE);
    AccessForms.RoleResult form = AccessForms.role(body, null, registry.names());
    Instant now = clock.instant();
    return uowFactory.execute(uow -> {
      lock.execute(uow, null);
      AccessSnapshot actor = snapshot.execute(uow, new SnapshotAccessOperation.Input(Set.of(rc.companyId())));
      AccessChecks.requireHeld(actor.of(rc.companyId(), rc.userId()), gives(form.fields(), form.permissions()));
      return createRole.execute(uow, new CreateRoleOperation.Input(rc.companyId(), form.fields(), form.permissions(),
          rc.userId(), rc.requestId(), now));
    });
  }

  /**
   * A role of a setup profile (docs/ARCHITECTURE.md §34), in the setup's
   * transaction: the body is POST's. No one holds anything in a new company
   * yet, so nothing is checked against the creator's own access; a
   * permission no loaded module declares is left out with a warning, as
   * stored grants are ignored (§16.5).
   */
  /** The code of {@code row} when the company already has a live role with it (setup skips it). */
  public Optional<String> existingForSetup(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    JsonNode code = row.get(Role.CODE.name());
    return code == null || !code.isTextual() ? Optional.empty()
        : SetupReferences.find(uow, Role.DEF, ctx.companyId(), code.textValue()).map(id -> code.textValue());
  }

  public void createForSetup(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    Set<String> declared = registry.names();
    JsonNode listed = row.get("permissions");
    if (listed != null && listed.isArray()) {
      ArrayNode kept = row.arrayNode();
      for (JsonNode p : listed) {
        if (p.isTextual() && !declared.contains(p.textValue())) {
          ctx.warn("role " + row.path("code").asText() + ": no module declares permission " + p.textValue());
        } else if (p.isTextual() && PermissionRegistry.isPos(p.textValue())) {
          ctx.warn("role " + row.path("code").asText() + ": " + p.textValue() + " is a POS permission, left out");
        } else {
          kept.add(p);
        }
      }
      row = row.deepCopy().set("permissions", kept);
    }
    AccessForms.RoleResult form = AccessForms.role(row, null, declared);
    RequestContext rc = ctx.rc();
    createRole.execute(uow, new CreateRoleOperation.Input(rc.companyId(), form.fields(), form.permissions(),
        rc.userId(), rc.requestId(), clock.instant()));
  }

  public void update(RequestContext rc, long id, JsonNode body) {
    permissions.require(rc, MANAGE);
    Instant now = clock.instant();
    uowFactory.run(uow -> {
      lock.execute(uow, null);
      long company = rc.companyId();
      RoleDetails current = findRole.execute(uow, new FindRoleOperation.Input(company, id))
          .orElseThrow(() -> notFound(id));
      AccessForms.RoleResult form = AccessForms.role(body, current.role().fields(), registry.names());
      Set<String> newPermissions = form.permissions() != null ? form.permissions() : current.permissions();
      Set<String> added = new HashSet<>(gives(form.fields(), newPermissions));
      added.removeAll(gives(current.role().fields(), current.permissions()));

      AccessSnapshot before = snapshot.execute(uow, new SnapshotAccessOperation.Input(Set.of(company)));
      AccessChecks.requireHeld(before.of(company, rc.userId()), added);
      updateRole.execute(uow, new UpdateRoleOperation.Input(company, id, form.version(), form.fields(),
          form.permissions(), rc.userId(), rc.requestId(), now));
      AccessSnapshot after = snapshot.execute(uow, new SnapshotAccessOperation.Input(Set.of(company)));
      AccessChecks.requireNoSelfGain(before, after, rc.userId());
      AccessChecks.requireManagerRemains(before, after);
    });
    cache.invalidateAll();
  }

  /** What holding the role gives: nothing when disabled, every back-office permission when allPermissions. */
  private Set<String> gives(RoleFields role, Set<String> stored) {
    if (!role.isEnabled()) {
      return Set.of();
    }
    Set<String> out = new HashSet<>(role.allPermissions() ? registry.backOfficeNames() : stored);
    out.retainAll(registry.backOfficeNames());
    return out;
  }

  private static ResourceNotFoundException notFound(long id) {
    return new ResourceNotFoundException("NOT_FOUND", "Role " + id + " not found");
  }
}
