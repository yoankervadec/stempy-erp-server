package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The live register on a workstation, with its store; lock: FOR UPDATE, so its sessions open one at a time. */
public class FindTillOperation implements Operation<FindTillOperation.Input, Optional<PosSessionRepository.TillRegister>> {

  public record Input(long companyId, long workstationId, boolean lock) {
  }

  private final PosSessionRepository sessions;

  public FindTillOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Optional<PosSessionRepository.TillRegister> execute(UnitOfWork uow, Input in) {
    return sessions.registerOfWorkstation(uow, in.companyId(), in.workstationId(), in.lock());
  }
}
