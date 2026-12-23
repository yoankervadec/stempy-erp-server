package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The POS setup's options for the till (the defaults without a setup). */
public class LoadPosOptionsOperation implements Operation<LoadPosOptionsOperation.Input, PosSessionRepository.PosOptions> {

  public record Input(long companyId) {
  }

  private final PosSessionRepository sessions;

  public LoadPosOptionsOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public PosSessionRepository.PosOptions execute(UnitOfWork uow, Input in) {
    return sessions.options(uow, in.companyId());
  }
}
