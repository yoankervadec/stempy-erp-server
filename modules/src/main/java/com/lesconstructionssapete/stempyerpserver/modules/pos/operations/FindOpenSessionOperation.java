package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The register's open drawer session; lock: FOR UPDATE, so its movements and its close run one at a time. */
public class FindOpenSessionOperation implements Operation<FindOpenSessionOperation.Input, Optional<PosSessionRepository.StoredSession>> {

  public record Input(long companyId, long registerId, boolean lock) {
  }

  private final PosSessionRepository sessions;

  public FindOpenSessionOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Optional<PosSessionRepository.StoredSession> execute(UnitOfWork uow, Input in) {
    return sessions.openSession(uow, in.companyId(), in.registerId(), in.lock());
  }
}
