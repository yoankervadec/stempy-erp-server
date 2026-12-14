package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSetupRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The id of the company's live POS setup; empty if it has none. Input: the company id. */
public class FindPosSetupIdOperation implements Operation<Long, Optional<Long>> {

  private final PosSetupRepository setup;

  public FindPosSetupIdOperation(PosSetupRepository setup) {
    this.setup = setup;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Long companyId) {
    return setup.findSetupId(uow, companyId);
  }
}
