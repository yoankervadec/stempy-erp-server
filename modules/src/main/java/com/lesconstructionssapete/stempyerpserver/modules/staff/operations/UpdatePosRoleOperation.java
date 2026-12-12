package com.lesconstructionssapete.stempyerpserver.modules.staff.operations;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.PosRole;
import com.lesconstructionssapete.stempyerpserver.modules.staff.PosRoleFields;
import com.lesconstructionssapete.stempyerpserver.modules.staff.PosRoleRepository;
import com.lesconstructionssapete.stempyerpserver.modules.staff.PosRoleRepository.StoredPosRole;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Saves a POS role's fields and, when given, replaces its permissions, if
 * nobody changed it since {@code version} was read (the row is locked first).
 * Audited as UPDATED (entity "posRole") with what changed; nothing if nothing
 * did.
 */
public class UpdatePosRoleOperation implements Operation<UpdatePosRoleOperation.Input, Void> {

  /** @param permissions the new set; null: unchanged */
  public record Input(long companyId, long id, int version, PosRoleFields fields, Set<String> permissions,
      long actingUserId, String requestId, Instant now) {
  }

  private final PosRoleRepository roles;
  private final AuditLog audit;

  public UpdatePosRoleOperation(PosRoleRepository roles, AuditLog audit) {
    this.roles = roles;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    StoredPosRole current = roles.findForUpdate(uow, in.companyId(), in.id())
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "POS role " + in.id() + " not found"));
    if (current.version() != in.version()) {
      throw new ConflictException("VERSION_CONFLICT", "The POS role was changed by someone else; reload and retry");
    }
    Map<String, FieldChange> changes = new LinkedHashMap<>(PosRoleFields.changes(current.fields(), in.fields()));
    Set<String> before = roles.permissions(uow, in.companyId(), in.id());
    if (in.permissions() != null && !before.equals(in.permissions())) {
      roles.replacePermissions(uow, in.companyId(), in.id(), in.permissions(), in.actingUserId(), in.now());
      changes.put("permissions", new FieldChange(new ArrayList<>(before),
          new ArrayList<>(new TreeSet<>(in.permissions()))));
    }
    if (changes.isEmpty()) {
      return null;
    }
    if (roles.update(uow, in.companyId(), in.id(), in.version(), in.fields(), in.actingUserId(), in.now()) == 0) {
      throw new IllegalStateException("POS role " + in.id() + " changed while locked");
    }
    audit.record(uow, new AuditEntry(PosRole.DEF.name(), in.id(), in.companyId(), AuditEntry.UPDATED,
        in.actingUserId(), in.requestId(), in.now(), changes));
    return null;
  }
}
