package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Clock;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ResolveSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.RevokePosSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.RevokeSessionOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionAuthenticator;

/**
 * ORCHESTRATOR behind the platform's AuthFilter: one short transaction per
 * authenticated request (an indexed lookup, plus a last_seen_at update at most
 * once a minute).
 */
public class SessionService implements SessionAuthenticator {

  /** Real tokens are 43 characters; don't hash arbitrary junk. */
  private static final int MAX_TOKEN_LENGTH = 128;

  private final UnitOfWorkFactory uowFactory;
  private final ResolveSessionOperation resolveSession;
  private final RevokePosSessionOperation revokePosSession;
  private final RevokeSessionOperation revokeSession;
  private final Clock clock;

  public SessionService(UnitOfWorkFactory uowFactory, ResolveSessionOperation resolveSession,
      RevokePosSessionOperation revokePosSession, RevokeSessionOperation revokeSession, Clock clock) {
    this.uowFactory = uowFactory;
    this.resolveSession = resolveSession;
    this.revokePosSession = revokePosSession;
    this.revokeSession = revokeSession;
    this.clock = clock;
  }

  @Override
  public void endPosSession(String token) {
    if (token == null || token.length() > MAX_TOKEN_LENGTH) {
      return;
    }
    var now = clock.instant();
    uowFactory.execute(uow -> revokePosSession.execute(uow, new RevokePosSessionOperation.Input(token, now)));
  }

  @Override
  public void endTillSession(String token) {
    if (token == null || token.length() > MAX_TOKEN_LENGTH) {
      return;
    }
    var now = clock.instant();
    uowFactory.execute(uow -> revokeSession.execute(uow, new RevokeSessionOperation.Input(token, now)));
  }

  @Override
  public Optional<Principal> authenticate(String token) {
    if (token == null || token.length() > MAX_TOKEN_LENGTH) {
      return Optional.empty();
    }
    var now = clock.instant(); // whole seconds, see UsersModule
    return uowFactory.execute(uow -> resolveSession.execute(uow, new ResolveSessionOperation.Input(token, now)))
        .map(s -> new Principal(s.userId(), s.workDate(), s.isPos()
            ? new Pos(s.posCompanyId(), s.employeeId(), s.workstationId())
            : null, s.isTill() ? new Till(s.posCompanyId(), s.workstationId()) : null));
  }
}
