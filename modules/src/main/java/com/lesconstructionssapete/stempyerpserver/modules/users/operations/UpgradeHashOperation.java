package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Stores a stronger hash of a password that was just verified, when
 * PasswordHasher.needsRehash says the stored one uses a weaker setting
 * (raising the iteration count). The password is the same, so nothing is
 * audited and nothing else moves. Skipped, returning false, when the stored
 * hash changed since it was read.
 */
public class UpgradeHashOperation implements Operation<UpgradeHashOperation.Input, Boolean> {

  /** @param credentialId the user_credentials row */
  public record Input(long credentialId, String oldHash, String newHash) {
    @Override
    public String toString() {
      return "Input[credentialId=" + credentialId + "]";
    }
  }

  private final UserAccountRepository accounts;

  public UpgradeHashOperation(UserAccountRepository accounts) {
    this.accounts = accounts;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return accounts.upgradePasswordHash(uow, in.credentialId(), in.oldHash(), in.newHash());
  }
}
