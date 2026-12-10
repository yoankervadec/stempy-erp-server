package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.AccessRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Those of these company ids that exist, enabled or not. */
public class FindCompaniesOperation implements Operation<Set<Long>, Set<Long>> {

  private final AccessRepository access;

  public FindCompaniesOperation(AccessRepository access) {
    this.access = access;
  }

  @Override
  public Set<Long> execute(UnitOfWork uow, Set<Long> ids) {
    return access.existingCompanies(uow, ids);
  }
}
