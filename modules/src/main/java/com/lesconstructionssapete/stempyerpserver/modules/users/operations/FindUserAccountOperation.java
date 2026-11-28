package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository.StoredUser;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live user account by id. */
public class FindUserAccountOperation implements Operation<Long, Optional<StoredUser>> {

  private final UserAccountRepository accounts;

  public FindUserAccountOperation(UserAccountRepository accounts) {
    this.accounts = accounts;
  }

  @Override
  public Optional<StoredUser> execute(UnitOfWork uow, Long id) {
    return accounts.findAccount(uow, id);
  }
}
