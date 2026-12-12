package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether a user is enabled, with an enabled membership in the (enabled) company. */
public class CheckActiveMemberOperation implements Operation<CheckActiveMemberOperation.Input, Boolean> {

  public record Input(long userId, long companyId) {
  }

  private final UserAccountRepository accounts;

  public CheckActiveMemberOperation(UserAccountRepository accounts) {
    this.accounts = accounts;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return accounts.isActiveMember(uow, in.userId(), in.companyId());
  }
}
