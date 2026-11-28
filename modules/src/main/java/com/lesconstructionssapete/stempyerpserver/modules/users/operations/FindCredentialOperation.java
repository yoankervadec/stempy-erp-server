package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.UserAccountRepository.Credential;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The current password of a live, enabled user, by id; empty if they have none. */
public class FindCredentialOperation implements Operation<Long, Optional<Credential>> {

  private final UserAccountRepository accounts;

  public FindCredentialOperation(UserAccountRepository accounts) {
    this.accounts = accounts;
  }

  @Override
  public Optional<Credential> execute(UnitOfWork uow, Long userId) {
    return accounts.findCredential(uow, userId);
  }
}
