package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindRoleGrantsOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/** The module's public API, delegating to the orchestrator that owns each action. */
final class UsersApiService implements UsersApi {

  private final AuthService auth;
  private final AuthorizationService authorization;
  private final FindRoleGrantsOperation findRoleGrants;

  UsersApiService(AuthService auth, AuthorizationService authorization, FindRoleGrantsOperation findRoleGrants) {
    this.auth = auth;
    this.authorization = authorization;
    this.findRoleGrants = findRoleGrants;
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
