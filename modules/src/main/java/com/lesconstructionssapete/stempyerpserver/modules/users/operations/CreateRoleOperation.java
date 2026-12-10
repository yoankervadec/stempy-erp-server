package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.Role;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleFields;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * Creates a role with its permissions (already checked against the
 * declared ones). Codes are unique across the install.
 *
 * Audited as CREATED (entity "role", install-wide), the permissions as one
 * "permissions" change.
 */
public class CreateRoleOperation implements Operation<CreateRoleOperation.Input, Long> {

  public record Input(RoleFields fields, Set<String> permissions, long actingUserId, String requestId, Instant now) {
  }

  private final RoleRepository roles;
  private final AuditLog audit;

  public CreateRoleOperation(RoleRepository roles, AuditLog audit) {
    this.roles = roles;
    this.audit = audit;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    if (roles.codeTaken(uow, in.fields().code())) {
      throw ValidationFailedException.field("code", "ALREADY_EXISTS", "is already used");
    }
    long id = roles.insert(uow, in.fields(), in.actingUserId(), in.now());
    roles.replacePermissions(uow, id, in.permissions(), in.actingUserId(), in.now());
    Map<String, FieldChange> changes = new LinkedHashMap<>(RoleFields.changes(null, in.fields()));
    if (!in.permissions().isEmpty()) {
      changes.put("permissions", new FieldChange(null, new ArrayList<>(in.permissions())));
    }
    audit.record(uow, new AuditEntry(Role.DEF.name(), id, SystemActor.COMPANY_ID, AuditEntry.CREATED, in.actingUserId(),
        in.requestId(), in.now(), changes));
    return id;
  }
}
