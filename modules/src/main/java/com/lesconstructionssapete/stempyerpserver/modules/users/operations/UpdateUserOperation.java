package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository.StoredUser;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserFields;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Saves a user account's name and enabled flag if nobody changed it since
 * {@code version} was read (the row is locked first). Disabling a user also
 * ends all their sessions. The SYSTEM user is the server's: refused.
 *
 * Audited as UPDATED (entity "user", install-wide) with what changed; nothing
 * if nothing did.
 */
public class UpdateUserOperation implements Operation<UpdateUserOperation.Input, Void> {

  public record Input(long id, int version, UserFields fields, long actingUserId, String requestId, Instant now) {
  }

  private final UserAccountRepository accounts;
  private final SessionRepository sessions;
  private final AuditLog audit;

  public UpdateUserOperation(UserAccountRepository accounts, SessionRepository sessions, AuditLog audit) {
    this.accounts = accounts;
    this.sessions = sessions;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    StoredUser current = accounts.findAccountForUpdate(uow, in.id())
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "User " + in.id() + " not found"));
    if (SystemActor.USER_NO.equalsIgnoreCase(current.fields().userNo())) {
      throw ValidationFailedException.field("userNo", "RESERVED_USER", "the server's own user can't be changed");
    }
    if (current.version() != in.version()) {
      throw new ConflictException("VERSION_CONFLICT", "The user was changed by someone else; reload and retry");
    }
    Map<String, FieldChange> changes = UserFields.changes(current.fields(), in.fields());
    if (changes.isEmpty()) {
      return null;
    }
    if (accounts.updateUser(uow, in.id(), in.version(), in.fields(), in.actingUserId(), in.now()) == 0) {
      throw new IllegalStateException("user " + in.id() + " changed while locked");
    }
    if (current.fields().isEnabled() && !in.fields().isEnabled()) {
      sessions.revokeAllForUser(uow, in.id(), in.now());
    }
    audit.record(uow, new AuditEntry(User.DEF.name(), in.id(), SystemActor.COMPANY_ID, AuditEntry.UPDATED, in.actingUserId(),
        in.requestId(), in.now(), changes));
    return null;
  }
}
