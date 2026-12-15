package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The POS setup's safe, over/short and rounding accounts (nulls without a setup). */
public class LoadSessionAccountsOperation implements Operation<LoadSessionAccountsOperation.Input, PosSessionRepository.SessionAccounts> {

  public record Input(long companyId) {
  }

  private final PosSessionRepository sessions;

  public LoadSessionAccountsOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public PosSessionRepository.SessionAccounts execute(UnitOfWork uow, Input in) {
    return sessions.accounts(uow, in.companyId());
  }
}
