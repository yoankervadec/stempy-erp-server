package com.lesconstructionssapete.stempyerpserver.modules.devices.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi.StoreAccountInfo;
import com.lesconstructionssapete.stempyerpserver.modules.devices.StoreAccountRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A user's store account in a company, enabled or not (§36.6). */
public class FindStoreAccountOperation implements Operation<FindStoreAccountOperation.Input, Optional<StoreAccountInfo>> {

  public record Input(long companyId, long userId) {
  }

  private final StoreAccountRepository repository;

  public FindStoreAccountOperation(StoreAccountRepository repository) {
    this.repository = repository;
  }

  @Override
  public Optional<StoreAccountInfo> execute(UnitOfWork uow, Input in) {
    return repository.ofUser(uow, in.companyId(), in.userId());
  }
}
