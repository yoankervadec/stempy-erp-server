package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredMovement;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A cash movement of the company by id, with its session's id. */
public class FindMovementOperation implements Operation<FindMovementOperation.Input, Optional<StoredMovement>> {

  public record Input(long companyId, long id) {
  }

  private final PosSessionRepository sessions;

  public FindMovementOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Optional<StoredMovement> execute(UnitOfWork uow, Input in) {
    return sessions.movement(uow, in.companyId(), in.id());
  }
}
