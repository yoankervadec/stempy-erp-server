package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;

/**
 * Ends the POS session with this token (docs/ARCHITECTURE.md §37.6), when the
 * AuthFilter finds its employee may no longer work there; an account
 * session's token is left alone. Returns how many sessions ended (0 or 1).
 */
public class RevokePosSessionOperation implements Operation<RevokePosSessionOperation.Input, Integer> {

  public record Input(String token, Instant now) {
    @Override
    public String toString() {
      return "Input[now=" + now + "]";
    }
  }

  private final SessionRepository sessions;

  public RevokePosSessionOperation(SessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Integer execute(UnitOfWork uow, Input in) {
    return sessions.revokePos(uow, SessionTokens.hash(in.token()), in.now());
  }
}
