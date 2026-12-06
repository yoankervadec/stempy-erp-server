package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi.RoleGrant;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A user's enabled roles in a company (for limits per role, §32.7). */
public class FindRoleGrantsOperation implements Operation<FindRoleGrantsOperation.Input, List<RoleGrant>> {

  public record Input(long userId, long companyId) {
  }

  private final UserAccountRepository accounts;

  public FindRoleGrantsOperation(UserAccountRepository accounts) {
    this.accounts = accounts;
  }

  @Override
  public List<RoleGrant> execute(UnitOfWork uow, Input in) {
    return accounts.findRoleGrants(uow, in.userId(), in.companyId());
  }
}
