package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Closes an open session (the caller holds its lock): one count per counted
 * tender type, then the session CLOSED with its cash figures and closing entry.
 */
public class CloseSessionOperation implements Operation<CloseSessionOperation.Input, Void> {

  /** @param detail the count by denomination as JSON text, or null */
  public record Count(long tenderTypeId, BigDecimal expected, BigDecimal counted, BigDecimal overShort,
      String detail) {
  }

  public record Input(long companyId, long sessionId, Instant closedAt, long employeeId, List<Count> counts,
      BigDecimal cashExpected, BigDecimal cashCounted, BigDecimal cashOverShort, BigDecimal closingFloat,
      Long journalEntryId, long userId) {
  }

  private final PosSessionRepository sessions;

  public CloseSessionOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    for (Count c : in.counts()) {
      sessions.insertCount(uow, in.companyId(), in.sessionId(), c.tenderTypeId(), c.expected(), c.counted(),
          c.overShort(), c.detail(), in.closedAt(), in.userId());
    }
    sessions.close(uow, in.companyId(), in.sessionId(), in.closedAt(), in.employeeId(), in.cashExpected(),
        in.cashCounted(), in.cashOverShort(), in.closingFloat(), in.journalEntryId(), in.userId());
    return null;
  }
}
