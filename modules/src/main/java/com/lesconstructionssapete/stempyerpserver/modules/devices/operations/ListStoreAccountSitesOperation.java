package com.lesconstructionssapete.stempyerpserver.modules.devices.operations;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.StoreAccountRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The site of a user's enabled store account in each company, by company. */
public class ListStoreAccountSitesOperation implements Operation<ListStoreAccountSitesOperation.Input, Map<Long, Long>> {

  public record Input(long userId) {
  }

  private final StoreAccountRepository repository;

  public ListStoreAccountSitesOperation(StoreAccountRepository repository) {
    this.repository = repository;
  }

  @Override
  public Map<Long, Long> execute(UnitOfWork uow, Input in) {
    return repository.sitesByCompany(uow, in.userId());
  }
}
