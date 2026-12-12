package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;

/** The latest a session with this token can last (its expires_at); empty if it was revoked or is unknown. */
public class FindSessionExpiryOperation implements Operation<FindSessionExpiryOperation.Input, Optional<Instant>> {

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
  public Optional<Instant> execute(UnitOfWork uow, Input in) {
    return sessions.findExpiresAt(uow, SessionTokens.hash(in.token()));
  }
}
