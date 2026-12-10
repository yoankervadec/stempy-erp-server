package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * Sets a user's PIN (already hashed), or clears it with null
 * (docs/ARCHITECTURE.md §32.7). Audited as PIN_SET or PIN_CLEARED (entity
 * "user", install-wide), the user as the actor, with no values.
 */
public class SetPinOperation implements Operation<SetPinOperation.Input, Void> {

  public record Input(long userId, String pinHash, String requestId, Instant now) {
    @Override
    public String toString() {
      return "Input[userId=" + userId + "]";
    }
  }

  private final UserAccountRepository accounts;
  private final AuditLog audit;

  public SetPinOperation(UserAccountRepository accounts, AuditLog audit) {
    this.accounts = accounts;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    accounts.setPin(uow, in.userId(), in.pinHash(), in.now());
    audit.record(uow, new AuditEntry(User.DEF.name(), in.userId(), SystemActor.COMPANY_ID,
        in.pinHash() == null ? "PIN_CLEARED" : "PIN_SET", in.userId(), in.requestId(), in.now(), Map.of()));
    return null;
  }
}
