package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.math.BigDecimal;
import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.CashMovementKind;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredMovement;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Writes a cash movement of an open session, numbered after its last one (the
 * caller holds the session's lock), and gives it back as stored.
 */
public class RecordCashMovementOperation implements Operation<RecordCashMovementOperation.Input, StoredMovement> {

  public record Input(long companyId, long sessionId, CashMovementKind kind, BigDecimal amount, Long glAccountId,
      String reasonCode, String note, long employeeId, Long approvedBy, Instant at, long userId) {
  }

  private final PosSessionRepository sessions;

  public RecordCashMovementOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public StoredMovement execute(UnitOfWork uow, Input in) {
    long id = sessions.insertMovement(uow, in.companyId(), in.sessionId(), in.kind(), in.amount(), in.glAccountId(),
        in.reasonCode(), in.note(), in.employeeId(), in.approvedBy(), in.at(), in.userId());
    return sessions.movement(uow, in.companyId(), id).orElseThrow();
  }
}
