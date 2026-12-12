package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository.PosSessionRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;

/**
 * The unrevoked POS session with this token: its company, employee,
 * workstation and expiry (docs/ARCHITECTURE.md §37.6); empty for an account
 * session's token or an unknown one. Whether it is live is the AuthFilter's
 * check, made before.
 */
public class FindPosSessionOperation implements Operation<FindPosSessionOperation.Input, Optional<PosSessionRow>> {

  public record Input(String token) {
    @Override
    public String toString() {
      return "Input[]";
    }
  }

  private final SessionRepository sessions;

  public FindPosSessionOperation(SessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Optional<PosSessionRow> execute(UnitOfWork uow, Input in) {
    return sessions.findPos(uow, SessionTokens.hash(in.token()));
  }
}
