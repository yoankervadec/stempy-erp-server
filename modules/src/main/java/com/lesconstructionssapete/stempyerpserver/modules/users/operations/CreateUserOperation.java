package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserFields;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * Creates a user account, with no password and no company: it can't log in
 * until it has both. The user number is unique across deleted users too
 * (one UNIQUE key; compared without case, like MySQL's collation).
 *
 * Audited as CREATED (entity "user", install-wide).
 */
public class CreateUserOperation implements Operation<CreateUserOperation.Input, Long> {

  public record Input(UserFields fields, long actingUserId, String requestId, Instant now) {
  }

  private final UserAccountRepository accounts;
  private final AuditLog audit;

  public CreateUserOperation(UserAccountRepository accounts, AuditLog audit) {
    this.accounts = accounts;
    this.audit = audit;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    UserFields f = in.fields();
    if (SystemActor.USER_NO.equalsIgnoreCase(f.userNo())) {
      throw ValidationFailedException.field("userNo", "RESERVED_USER", "is reserved for the server's own work");
    }
    if (accounts.findAnyByUserNo(uow, f.userNo()).isPresent()) {
      throw ValidationFailedException.field("userNo", "ALREADY_EXISTS", "is already used");
    }
    long id = accounts.insertUser(uow, f, in.actingUserId(), in.now());
    audit.record(uow, new AuditEntry(User.DEF.name(), id, SystemActor.COMPANY_ID, AuditEntry.CREATED, in.actingUserId(),
        in.requestId(), in.now(), UserFields.changes(null, f)));
    return id;
  }
}
