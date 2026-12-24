package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.time.Instant;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSession;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * The drawer opened for the closing count (docs/ARCHITECTURE.md §33.15 step
 * 9h): no movement, but in the session's history (DRAWER_KICKED), with the
 * employee, so no opening goes unseen.
 */
public class RecordDrawerKickOperation implements Operation<RecordDrawerKickOperation.Input, Void> {

  public record Input(long companyId, long sessionId, long employeeId, Instant at, long userId, String requestId) {
  }

  private final AuditLog audit;

  public RecordDrawerKickOperation(AuditLog audit) {
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    audit.record(uow, new AuditEntry(PosSession.DEF.name(), in.sessionId(), in.companyId(), "DRAWER_KICKED",
        in.userId(), in.requestId(), in.at(),
        Map.of("employeeId", new FieldChange(null, String.valueOf(in.employeeId())))));
    return null;
  }
}
