package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Clock;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.users.operations.EndPosSessionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.EndWorkstationPosSessionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindPosSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.OpenPosSessionOperation;

import com.lesconstructionssapete.stempyerpserver.modules.users.operations.CheckActiveMemberOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindRoleGrantsOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/** The module's public API, delegating to the orchestrator that owns each action. */
final class UsersApiService implements UsersApi {

  private final AuthService auth;
  private final AuthorizationService authorization;
  private final FindRoleGrantsOperation findRoleGrants;
  private final CheckActiveMemberOperation checkActiveMember;
  private final OpenPosSessionOperation openPosSession;
  private final EndPosSessionsOperation endPosSessions;
  private final EndWorkstationPosSessionsOperation endWorkstationPosSessions;
  private final FindPosSessionOperation findPosSession;
  private final AuthSettings settings;
  private final Clock clock;
  private final StoreAccountHints storeAccounts;

  UsersApiService(AuthService auth, AuthorizationService authorization, FindRoleGrantsOperation findRoleGrants,
      CheckActiveMemberOperation checkActiveMember, OpenPosSessionOperation openPosSession,
      EndPosSessionsOperation endPosSessions, EndWorkstationPosSessionsOperation endWorkstationPosSessions,
      FindPosSessionOperation findPosSession, AuthSettings settings, Clock clock, StoreAccountHints storeAccounts) {
    this.auth = auth;
    this.authorization = authorization;
    this.findRoleGrants = findRoleGrants;
    this.checkActiveMember = checkActiveMember;
    this.openPosSession = openPosSession;
    this.endPosSessions = endPosSessions;
    this.endWorkstationPosSessions = endWorkstationPosSessions;
    this.findPosSession = findPosSession;
    this.settings = settings;
    this.clock = clock;
    this.storeAccounts = storeAccounts;
  }

  @Override
  public PosSession openPosSession(UnitOfWork uow, String accountToken, long companyId, long employeeId,
      long workstationId, String clientIp, String userAgent) {
    return openPosSession.execute(uow, new OpenPosSessionOperation.Input(accountToken, companyId, employeeId,
        workstationId, clock.instant(), clientIp, userAgent));
  }

  @Override
  public void endPosSessions(UnitOfWork uow, String token) {
    endPosSessions.execute(uow, new EndPosSessionsOperation.Input(token, clock.instant()));
  }

  @Override
  public void endPosSessionsAt(UnitOfWork uow, long companyId, Collection<Long> workstationIds) {
    endWorkstationPosSessions.execute(uow, new EndWorkstationPosSessionsOperation.Input(companyId,
        List.copyOf(workstationIds), clock.instant()));
  }

  @Override
  public Optional<PosSessionInfo> posSession(UnitOfWork uow, String token) {
    return findPosSession.execute(uow, new FindPosSessionOperation.Input(token))
        .map(s -> new PosSessionInfo(s.companyId(), s.employeeId(), s.workstationId(), s.expiresAt(),
            settings.posIdleTimeout().toSeconds()));
  }

  @Override
  public void storeAccounts(StoreAccountLookup lookup) {
    storeAccounts.use(Objects.requireNonNull(lookup, "lookup"));
  }

  @Override
  public boolean isActiveMember(UnitOfWork uow, long companyId, long userId) {
    return checkActiveMember.execute(uow, new CheckActiveMemberOperation.Input(userId, companyId));
  }

  @Override
  public List<RoleGrant> roles(UnitOfWork uow, long companyId, long userId) {
    return findRoleGrants.execute(uow, new FindRoleGrantsOperation.Input(userId, companyId));
  }

  @Override
  public void setPassword(String userNo, char[] password) {
    auth.setPassword(userNo, password);
  }

  @Override
  public void assignRole(String userNo, String companyCode, String roleCode) {
    authorization.assignRole(userNo, companyCode, roleCode, SystemActor.USER_ID);
  }
}
