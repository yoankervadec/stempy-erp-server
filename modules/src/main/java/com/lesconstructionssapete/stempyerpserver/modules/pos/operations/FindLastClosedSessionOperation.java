package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The register's last closed session: what it left in the drawer, its Z report. */
public class FindLastClosedSessionOperation implements Operation<FindLastClosedSessionOperation.Input, Optional<PosSessionRepository.StoredSession>> {

  public record Input(long companyId, long registerId) {
  }

  private final PosSessionRepository sessions;

  public FindLastClosedSessionOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Optional<PosSessionRepository.StoredSession> execute(UnitOfWork uow, Input in) {
    return sessions.lastClosed(uow, in.companyId(), in.registerId());
  }
}
