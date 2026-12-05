package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.UnauthenticatedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;

/**
 * Sets the work date of the caller's own session (§23.15 C13): the date
 * documents and postings default to; null goes back to today. Not audited:
 * it belongs to a session and only changes defaults, never what is posted.
 */
public class SetWorkDateOperation implements Operation<SetWorkDateOperation.Input, Void> {

  /** @param workDate null: today */
  public record Input(String token, LocalDate workDate) {
    @Override
    public String toString() {
      return "Input[workDate=" + workDate + "]";
    }
  }

  private final SessionRepository sessions;

  public SetWorkDateOperation(SessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    if (sessions.setWorkDate(uow, SessionTokens.hash(in.token()), in.workDate()) == 0) {
      throw new UnauthenticatedException("SESSION_INVALID", "The session is invalid or has expired");
    }
    return null;
  }
}
