package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;

/**
 * POS sign-out (docs/ARCHITECTURE.md §37.6): with a POS session's token, ends
 * that session; with an account session's, ends the POS sessions under it and
 * leaves the account signed in. Returns how many sessions ended.
 */
public class EndPosSessionsOperation implements Operation<EndPosSessionsOperation.Input, Integer> {

  public record Input(String token, Instant now) {
    @Override
    public String toString() {
      return "Input[now=" + now + "]";
    }
  }

  private final SessionRepository sessions;

  public EndPosSessionsOperation(SessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Integer execute(UnitOfWork uow, Input in) {
    byte[] hash = SessionTokens.hash(in.token());
    return sessions.isPos(uow, hash) ? sessions.revoke(uow, hash, in.now())
        : sessions.revokePosSessionsOf(uow, hash, in.now());
  }
}
