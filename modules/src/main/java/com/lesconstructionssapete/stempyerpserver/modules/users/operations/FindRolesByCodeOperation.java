package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.List;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository.RoleRef;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live roles with these codes, by code; a code with no role is left out. */
public class FindRolesByCodeOperation implements Operation<FindRolesByCodeOperation.Input, List<RoleRef>> {

  public record Input(long companyId, Set<String> codes) {
  }

  private final RoleRepository roles;

  public FindRolesByCodeOperation(RoleRepository roles) {
    this.roles = roles;
  }

  @Override
  public List<RoleRef> execute(UnitOfWork uow, Input in) {
    return roles.findByCodes(uow, in.companyId(), in.codes());
  }
}
