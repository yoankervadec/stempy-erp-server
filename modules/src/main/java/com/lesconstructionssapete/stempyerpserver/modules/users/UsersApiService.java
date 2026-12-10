package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/** The module's public API, delegating to the orchestrator that owns each action. */
final class UsersApiService implements UsersApi {

  private final AuthService auth;
  private final AuthorizationService authorization;
  private final PinService pins;

  UsersApiService(AuthService auth, AuthorizationService authorization, PinService pins) {
    this.auth = auth;
    this.authorization = authorization;
    this.pins = pins;
  }

  @Override
  public Optional<Approver> approver(UnitOfWork uow, long companyId, String userNo, String pin) {
    return pins.approver(uow, companyId, userNo, pin);
  }

  @Override
  public List<RoleGrant> roles(UnitOfWork uow, long companyId, long userId) {
    return pins.roles(uow, companyId, userId);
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
