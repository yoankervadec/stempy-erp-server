package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.AccessRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The first step of every access change: waits for any other access change to
 * commit (AccessRepository.lockCompanies), so the checks that follow see it.
 */
public class LockAccessOperation implements Operation<Void, Void> {

  private final AccessRepository access;

  public LockAccessOperation(AccessRepository access) {
    this.access = access;
  }

  @Override
  public Void execute(UnitOfWork uow, Void in) {
    access.lockCompanies(uow);
    return null;
  }
}
