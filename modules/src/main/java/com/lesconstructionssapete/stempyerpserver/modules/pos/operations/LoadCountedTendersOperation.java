package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's enabled tender types counted at a session's close, in their order. */
public class LoadCountedTendersOperation implements Operation<LoadCountedTendersOperation.Input, List<PosSessionRepository.CountedTender>> {

  public record Input(long companyId) {
  }

  private final PosSessionRepository sessions;

  public LoadCountedTendersOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public List<PosSessionRepository.CountedTender> execute(UnitOfWork uow, Input in) {
    return sessions.countedTenders(uow, in.companyId());
  }
}
