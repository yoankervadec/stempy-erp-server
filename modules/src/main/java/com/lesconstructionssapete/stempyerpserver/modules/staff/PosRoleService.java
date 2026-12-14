package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.CreatePosRoleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindPosRoleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindPosRoleOperation.PosRoleDetails;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.UpdatePosRoleOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry.Permission;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupContext;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupReferences;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR for the request company's POS roles (docs/ARCHITECTURE.md
 * §37.2): create and change them, with their permissions, which may only be
 * POS ones (pos.*, 422 NOT_A_POS_PERMISSION). Reads go through the generic
 * entity routes, except a role's permissions (rows, not fields) and the list
 * of POS permissions a role can name.
 *
 * Unlike user roles there is no escalation check: a POS role gives nothing in
 * the back office, so staff.posRole.manage is trusted with every POS
 * permission.
 */
public class PosRoleService {

  public static final String READ = "staff.posRole.read";
  public static final String MANAGE = "staff.posRole.manage";

  /** One permission as the POS role editor lists it; {@code declared} false: stored, but no module declares it. */
  public record PosPermissionView(String name, String description, boolean declared, String group) {
  }

  /** GET {path}/{id}/permissions: what the POS role gives, by name. */
  public record PosRolePermissions(long posRoleId, String code, int version, boolean allPermissions,
      List<PosPermissionView> permissions) {
  }

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final PermissionRegistry registry;
  private final Clock clock;
  private final FindPosRoleOperation findRole;
  private final CreatePosRoleOperation createRole;
  private final UpdatePosRoleOperation updateRole;

  public PosRoleService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, PermissionRegistry registry,
      Clock clock, FindPosRoleOperation findRole, CreatePosRoleOperation createRole,
      UpdatePosRoleOperation updateRole) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.registry = registry;
    this.clock = clock;
    this.findRole = findRole;
    this.createRole = createRole;
    this.updateRole = updateRole;
  }

  /** Every declared POS permission, by name: what POS roles can name. */
  public List<PosPermissionView> declaredPermissions(RequestContext rc) {
    permissions.require(rc, READ);
    return registry.all().stream()
        .filter(p -> PermissionRegistry.isPos(p.name()))
        .map(p -> view(p.name(), p.description(), true))
        .sorted(Comparator.comparing(PosPermissionView::name))
        .toList();
  }

  /** What the POS role gives; stored names no module declares any more are listed with declared false. */
  public PosRolePermissions rolePermissions(RequestContext rc, long id) {
    permissions.require(rc, READ);
    PosRoleDetails role = uowFactory.executeReadOnly(uow -> findRole.execute(uow,
        new FindPosRoleOperation.Input(rc.companyId(), id))).orElseThrow(() -> notFound(id));
    Map<String, Permission> declared = registry.all().stream()
        .collect(Collectors.toMap(Permission::name, Function.identity()));
    List<PosPermissionView> list = role.permissions().stream()
        .map(name -> declared.containsKey(name) ? view(name, declared.get(name).description(), true)
            : view(name, null, false))
        .toList();
    return new PosRolePermissions(role.role().id(), role.role().fields().code(), role.role().version(),
        role.role().fields().allPermissions(), list);
  }

  /** Returns the new POS role's id. */
  public long create(RequestContext rc, JsonNode body) {
    permissions.require(rc, MANAGE);
    PosRoleForms.Result form = PosRoleForms.parse(body, null, registry.names());
    Instant now = clock.instant();
    return uowFactory.execute(uow -> createRole.execute(uow, new CreatePosRoleOperation.Input(rc.companyId(),
        form.fields(), form.permissions(), rc.userId(), rc.requestId(), now)));
  }

  /** The code of {@code row} when the company already has a live POS role with it (setup skips it). */
  public Optional<String> existingForSetup(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    JsonNode code = row.get(PosRole.CODE.name());
    return code == null || !code.isTextual() ? Optional.empty()
        : SetupReferences.find(uow, PosRole.DEF, ctx.companyId(), code.textValue()).map(id -> code.textValue());
  }

  /**
   * A profile's pos-roles.json row: a POS role as create takes it. A
   * permission no module declares, or one that isn't a POS permission, is
   * left out with a warning, so a profile still applies when a module drops
   * one.
   */
  public void createForSetup(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    Set<String> declared = registry.names();
    JsonNode listed = row.get("permissions");
    if (listed != null && listed.isArray()) {
      ArrayNode kept = row.arrayNode();
      for (JsonNode p : listed) {
        if (p.isTextual() && !declared.contains(p.textValue())) {
          ctx.warn("POS role " + row.path("code").asText() + ": no module declares permission " + p.textValue());
        } else if (p.isTextual() && !PermissionRegistry.isPos(p.textValue())) {
          ctx.warn("POS role " + row.path("code").asText() + ": " + p.textValue()
              + " isn't a POS permission, left out");
        } else {
          kept.add(p);
        }
      }
      row = row.deepCopy().set("permissions", kept);
    }
    PosRoleForms.Result form = PosRoleForms.parse(row, null, declared);
    RequestContext rc = ctx.rc();
    createRole.execute(uow, new CreatePosRoleOperation.Input(rc.companyId(), form.fields(), form.permissions(),
        rc.userId(), rc.requestId(), clock.instant()));
  }

  public void update(RequestContext rc, long id, JsonNode body) {
    permissions.require(rc, MANAGE);
    Instant now = clock.instant();
    uowFactory.run(uow -> {
      PosRoleDetails current = findRole.execute(uow, new FindPosRoleOperation.Input(rc.companyId(), id))
          .orElseThrow(() -> notFound(id));
      PosRoleForms.Result form = PosRoleForms.parse(body, current.role().fields(), registry.names());
      updateRole.execute(uow, new UpdatePosRoleOperation.Input(rc.companyId(), id, form.version(), form.fields(),
          form.permissions(), rc.userId(), rc.requestId(), now));
    });
  }

  private static PosPermissionView view(String name, String description, boolean declared) {
    return new PosPermissionView(name, description, declared, PermissionRegistry.group(name));
  }

  private static ResourceNotFoundException notFound(long id) {
    return new ResourceNotFoundException("NOT_FOUND", "POS role " + id + " not found");
  }
}
