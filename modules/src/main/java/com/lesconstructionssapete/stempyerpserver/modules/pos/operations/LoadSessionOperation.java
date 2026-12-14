package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.CountedTender;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredCount;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredMovement;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredSession;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.TillRegister;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Everything a session's X or Z report shows: the session, its register and
 * store, its movements, and its counts with their tender types (for an open
 * session: none, and the tender types counted today).
 */
public class LoadSessionOperation implements Operation<LoadSessionOperation.Input, Optional<LoadSessionOperation.SessionData>> {

  public record Input(long companyId, long sessionId) {
  }

  /** @param tenders what counts name, or for an open session the tender types counted now */
  public record SessionData(StoredSession session, TillRegister register, List<StoredMovement> movements,
      List<StoredCount> counts, List<CountedTender> tenders) {
  }

  private final PosSessionRepository sessions;

  public LoadSessionOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Optional<SessionData> execute(UnitOfWork uow, Input in) {
    return sessions.session(uow, in.companyId(), in.sessionId()).map(s -> {
      List<StoredCount> counts = sessions.counts(uow, in.companyId(), s.id());
      List<CountedTender> tenders = counts.isEmpty() ? sessions.countedTenders(uow, in.companyId())
          : sessions.tenders(uow, in.companyId(), counts.stream().map(StoredCount::tenderTypeId).toList());
      return new SessionData(s, sessions.register(uow, in.companyId(), s.registerId()).orElseThrow(),
          sessions.movements(uow, in.companyId(), s.id()), counts, tenders);
    });
  }
}
