package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether a register ever had a drawer session: it then keeps its history and can't be deleted. */
public class RegisterHasSessionsOperation implements Operation<RegisterHasSessionsOperation.Input, Boolean> {

  public record Input(long companyId, long registerId) {
  }

  private final PosSessionRepository sessions;

  public RegisterHasSessionsOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return sessions.hasSessions(uow, in.companyId(), in.registerId());
  }
}
