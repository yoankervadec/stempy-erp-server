package com.lesconstructionssapete.stempyerpserver.modules.staff.operations;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.PosRole;
import com.lesconstructionssapete.stempyerpserver.modules.staff.PosRoleFields;
import com.lesconstructionssapete.stempyerpserver.modules.staff.PosRoleRepository;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Creates a POS role with its permissions (already checked: declared POS
 * ones). Codes are unique among the company's live POS roles. Audited as
 * CREATED (entity "posRole"), the permission list as one change.
 */
public class CreatePosRoleOperation implements Operation<CreatePosRoleOperation.Input, Long> {

  public record Input(long companyId, PosRoleFields fields, Set<String> permissions, long actingUserId,
      String requestId, Instant now) {
  }

  private final PosRoleRepository roles;
  private final AuditLog audit;

  public CreatePosRoleOperation(PosRoleRepository roles, AuditLog audit) {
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
    Map<String, FieldChange> changes = new LinkedHashMap<>(PosRoleFields.changes(null, in.fields()));
    if (!in.permissions().isEmpty()) {
      changes.put("permissions", new FieldChange(null, new ArrayList<>(in.permissions())));
    }
    audit.record(uow, new AuditEntry(PosRole.DEF.name(), id, in.companyId(), AuditEntry.CREATED,
        in.actingUserId(), in.requestId(), in.now(), changes));
    return id;
  }
}
