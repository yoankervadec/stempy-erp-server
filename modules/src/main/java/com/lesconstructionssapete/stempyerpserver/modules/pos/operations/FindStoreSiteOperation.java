package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSetupRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The site of a live store; empty if there is no such store. */
public class FindStoreSiteOperation implements Operation<FindStoreSiteOperation.Input, Optional<Long>> {

  public record Input(long companyId, long storeId) {
  }

  private final PosSetupRepository setup;

  public FindStoreSiteOperation(PosSetupRepository setup) {
    this.setup = setup;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Input input) {
    return setup.storeSiteId(uow, input.companyId(), input.storeId());
  }
}
