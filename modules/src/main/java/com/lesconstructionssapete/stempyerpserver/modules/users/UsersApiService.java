package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.util.List;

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

  UsersApiService(AuthService auth, AuthorizationService authorization, FindRoleGrantsOperation findRoleGrants,
      CheckActiveMemberOperation checkActiveMember) {
    this.auth = auth;
    this.authorization = authorization;
    this.findRoleGrants = findRoleGrants;
    this.checkActiveMember = checkActiveMember;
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
