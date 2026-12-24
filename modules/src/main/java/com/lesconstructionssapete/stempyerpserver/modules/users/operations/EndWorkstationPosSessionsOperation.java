package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;
import java.util.Collection;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Ends the live POS sessions opened on these workstations of a company, and
 * the account sessions bound to them (docs/ARCHITECTURE.md §37.6, §37.8): their key changed, so no session opened
 * before may follow the workstation to another computer. Returns how many
 * ended.
 */
public class EndWorkstationPosSessionsOperation
    implements Operation<EndWorkstationPosSessionsOperation.Input, Integer> {

  public record Input(long companyId, Collection<Long> workstationIds, Instant now) {
  }

  private final SessionRepository sessions;

  public EndWorkstationPosSessionsOperation(SessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Integer execute(UnitOfWork uow, Input in) {
    return in.workstationIds().isEmpty() ? 0
        : sessions.revokeSessionsAt(uow, in.companyId(), in.workstationIds(), in.now());
  }
}
