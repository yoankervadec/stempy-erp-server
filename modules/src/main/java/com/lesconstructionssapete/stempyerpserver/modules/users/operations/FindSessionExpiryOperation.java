package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository.SessionEnd;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;

/** How long a session with this token can last (its expires_at, and whether it idles out); empty if it was revoked or is unknown. */
public class FindSessionExpiryOperation implements Operation<FindSessionExpiryOperation.Input, Optional<SessionEnd>> {

  public record Input(String token) {
    @Override
    public String toString() {
      return "Input[]";
    }
  }

  private final SessionRepository sessions;

  public FindSessionExpiryOperation(SessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Optional<SessionEnd> execute(UnitOfWork uow, Input in) {
    return sessions.findEnd(uow, SessionTokens.hash(in.token()));
  }
}
