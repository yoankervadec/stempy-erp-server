package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Writes a register's new OPEN session, numbered after its last one. The
 * caller holds the register's lock; the open_key unique key refuses a second
 * open session should it not.
 */
public class OpenSessionOperation implements Operation<OpenSessionOperation.Input, OpenSessionOperation.Opened> {

  /** @param openingCount the count by denomination as JSON text, or null */
  public record Input(long companyId, long registerId, long workstationId, LocalDate businessDate, Instant openedAt,
      long employeeId, BigDecimal openingFloat, String openingCount, BigDecimal floatFromSafe, long userId) {
  }

  public record Opened(long id, int sessionNo) {
  }

  private final PosSessionRepository sessions;

  public OpenSessionOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Opened execute(UnitOfWork uow, Input in) {
    int no = sessions.nextSessionNo(uow, in.companyId(), in.registerId());
    long id = sessions.insertSession(uow, in.companyId(), in.registerId(), no, in.workstationId(),
        in.businessDate(), in.openedAt(), in.employeeId(), in.openingFloat(), in.openingCount(),
        in.floatFromSafe(), in.userId());
    return new Opened(id, no);
  }
}
