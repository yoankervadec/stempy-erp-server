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

/**
 * Creates a role in a company with its permissions (already checked against
 * the declared ones). Codes are unique among the company's live roles.
 *
 * Audited as CREATED (entity "role", in that company), the permissions as one
 * "permissions" change.
 */
public class CreateRoleOperation implements Operation<CreateRoleOperation.Input, Long> {

  public record Input(long companyId, RoleFields fields, Set<String> permissions, long actingUserId,
      String requestId, Instant now) {
  }

  private final RoleRepository roles;
  private final AuditLog audit;

  public CreateRoleOperation(RoleRepository roles, AuditLog audit) {
    this.roles = roles;
    this.audit = audit;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    if (roles.codeTaken(uow, in.companyId(), in.fields().code())) {
      throw ValidationFailedException.field("code", "ALREADY_EXISTS", "is already used");
    }
    long id = roles.insert(uow, in.companyId(), in.fields(), in.actingUserId(), in.now());
    roles.replacePermissions(uow, in.companyId(), id, in.permissions(), in.actingUserId(), in.now());
    Map<String, FieldChange> changes = new LinkedHashMap<>(RoleFields.changes(null, in.fields()));
    if (!in.permissions().isEmpty()) {
      changes.put("permissions", new FieldChange(null, new ArrayList<>(in.permissions())));
    }
    audit.record(uow, new AuditEntry(Role.DEF.name(), id, in.companyId(), AuditEntry.CREATED, in.actingUserId(),
        in.requestId(), in.now(), changes));
    return id;
  }
}
