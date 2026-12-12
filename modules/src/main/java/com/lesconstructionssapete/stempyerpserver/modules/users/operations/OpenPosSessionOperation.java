package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository.AccountSession;
import com.lesconstructionssapete.stempyerpserver.modules.users.SessionRepository.NewPosSession;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi.PosSession;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.UnauthenticatedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;

/**
 * Opens a POS session (docs/ARCHITECTURE.md §37.6) under a live account
 * session, and returns its token, which exists in clear only in this return
 * value. It expires with its parent, and replaces the parent's other POS
 * sessions: one employee at a time on a till.
 */
public class OpenPosSessionOperation implements Operation<OpenPosSessionOperation.Input, PosSession> {

  public record Input(String accountToken, long companyId, long employeeId, long workstationId, Instant now,
      String clientIp, String userAgent) {
    @Override
    public String toString() {
      return "Input[companyId=" + companyId + ", employeeId=" + employeeId + ", workstationId=" + workstationId
          + ", now=" + now + "]";
    }
  }

  private final SessionRepository sessions;
  private final AuthSettings settings;

  public OpenPosSessionOperation(SessionRepository sessions, AuthSettings settings) {
    this.sessions = sessions;
    this.settings = settings;
  }

  @Override
  public PosSession execute(UnitOfWork uow, Input in) {
    AccountSession parent = sessions.findLiveAccountSessionForUpdate(uow, SessionTokens.hash(in.accountToken()),
        in.now(), in.now().minus(settings.idleTimeout()))
        .orElseThrow(() -> new UnauthenticatedException("SESSION_INVALID", "The session is invalid or has expired"));
    sessions.revokePosSessionsOf(uow, parent.id(), in.now());
    String token = SessionTokens.newToken();
    sessions.insertPos(uow, new NewPosSession(parent.id(), parent.userId(), SessionTokens.hash(token), in.now(),
        parent.expiresAt(), in.companyId(), in.employeeId(), in.workstationId(), in.clientIp(), in.userAgent()));
    return new PosSession(token, parent.expiresAt(), settings.posIdleTimeout().toSeconds());
  }
}
