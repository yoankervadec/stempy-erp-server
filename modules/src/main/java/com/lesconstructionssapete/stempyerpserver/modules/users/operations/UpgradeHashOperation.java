package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Stores a stronger hash of a password or PIN that was just verified, when
 * PasswordHasher.needsRehash says the stored one uses a weaker setting
 * (raising the iteration count). The secret is the same, so nothing is
 * audited and nothing else moves. Skipped, returning false, when the stored
 * hash changed since it was read.
 */
public class UpgradeHashOperation implements Operation<UpgradeHashOperation.Input, Boolean> {

  public enum Secret {
    /** A user_credentials row, by its id. */
    PASSWORD,
    /** A user's PIN, by the user's id. */
    PIN
  }

  public record Input(Secret secret, long id, String oldHash, String newHash) {
    @Override
    public String toString() {
      return "Input[secret=" + secret + ", id=" + id + "]";
    }
  }

  private final UserAccountRepository accounts;

  public UpgradeHashOperation(UserAccountRepository accounts) {
    this.accounts = accounts;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return switch (in.secret()) {
      case PASSWORD -> accounts.upgradePasswordHash(uow, in.id(), in.oldHash(), in.newHash());
      case PIN -> accounts.upgradePinHash(uow, in.id(), in.oldHash(), in.newHash());
    };
  }
}
