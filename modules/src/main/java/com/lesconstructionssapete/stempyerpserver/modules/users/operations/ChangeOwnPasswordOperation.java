package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository.UserRef;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * Replaces the caller's own password (already verified and hashed) if it is
 * still the one that was verified: the credential row is locked and its id
 * compared, so a reset made meanwhile by an administrator isn't overwritten
 * (409 PASSWORD_CHANGED). Ends every other session of the user; the one
 * making the change stays open.
 *
 * Audited as PASSWORD_CHANGED (entity "user", install-wide), the user as the
 * actor, with no values.
 */
public class ChangeOwnPasswordOperation implements Operation<ChangeOwnPasswordOperation.Input, Void> {

  /**
   * @param credentialId the credential whose password was verified
   * @param keepTokenHash the session making the change
   */
  public record Input(long userId, long credentialId, String passwordHash, byte[] keepTokenHash, String requestId,
      Instant now) {
    @Override
    public String toString() {
      return "Input[userId=" + userId + "]";
    }
  }

  private final UserAccountRepository accounts;
  private final SessionRepository sessions;
  private final AuditLog audit;

  public ChangeOwnPasswordOperation(UserAccountRepository accounts, SessionRepository sessions, AuditLog audit) {
    this.accounts = accounts;
    this.sessions = sessions;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    accounts.findCredentialForUpdate(uow, in.userId())
        .filter(c -> c.id() == in.credentialId())
        .orElseThrow(() -> new ConflictException("PASSWORD_CHANGED",
            "Your password was changed meanwhile; try again with the new one"));
    accounts.replacePassword(uow, new UserRef(in.userId()), in.passwordHash(), in.userId(), in.now());
    sessions.revokeOthersForUser(uow, in.userId(), in.keepTokenHash(), in.now());
    audit.record(uow, new AuditEntry(User.DEF.name(), in.userId(), SystemActor.COMPANY_ID, "PASSWORD_CHANGED", in.userId(),
        in.requestId(), in.now(), Map.of()));
    return null;
  }
}
