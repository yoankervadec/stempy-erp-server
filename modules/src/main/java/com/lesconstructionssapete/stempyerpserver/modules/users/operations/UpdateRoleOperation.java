package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.Role;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleFields;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository.StoredRole;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * Saves a role's fields and, when given, replaces its permissions, if nobody
 * changed it since {@code version} was read (the row is locked first). The
 * version moves on either change.
 *
 * Audited as UPDATED (entity "role", install-wide) with what changed; nothing
 * if nothing did.
 */
public class UpdateRoleOperation implements Operation<UpdateRoleOperation.Input, Void> {

  /** @param permissions the new set; null: unchanged */
  public record Input(long id, int version, RoleFields fields, Set<String> permissions, long actingUserId,
      String requestId, Instant now) {
  }

  private final RoleRepository roles;
  private final AuditLog audit;

  public UpdateRoleOperation(RoleRepository roles, AuditLog audit) {
    this.roles = roles;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    StoredRole current = roles.findForUpdate(uow, in.id())
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Role " + in.id() + " not found"));
    if (current.version() != in.version()) {
      throw new ConflictException("VERSION_CONFLICT", "The role was changed by someone else; reload and retry");
    }
    Map<String, FieldChange> changes = new LinkedHashMap<>(RoleFields.changes(current.fields(), in.fields()));
    Set<String> before = roles.permissions(uow, in.id());
    if (in.permissions() != null && !before.equals(in.permissions())) {
      roles.replacePermissions(uow, in.id(), in.permissions(), in.actingUserId(), in.now());
      changes.put("permissions", new FieldChange(new ArrayList<>(before),
          new ArrayList<>(new TreeSet<>(in.permissions()))));
    }
    if (changes.isEmpty()) {
      return null;
    }
    if (roles.update(uow, in.id(), in.version(), in.fields(), in.actingUserId(), in.now()) == 0) {
      throw new IllegalStateException("role " + in.id() + " changed while locked");
    }
    audit.record(uow, new AuditEntry(Role.DEF.name(), in.id(), SystemActor.COMPANY_ID, AuditEntry.UPDATED, in.actingUserId(),
        in.requestId(), in.now(), changes));
    return null;
  }
}
