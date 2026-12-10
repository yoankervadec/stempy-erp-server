package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository.StoredRole;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live role of the company, with its stored permissions. */
public class FindRoleOperation implements Operation<FindRoleOperation.Input, Optional<FindRoleOperation.RoleDetails>> {

  public record Input(long companyId, long id) {
  }

  /** @param permissions as stored, sorted (may include names no longer declared) */
  public record RoleDetails(StoredRole role, Set<String> permissions) {
  }

  private final RoleRepository roles;

  public FindRoleOperation(RoleRepository roles) {
    this.roles = roles;
  }

  @Override
  public Optional<RoleDetails> execute(UnitOfWork uow, Input in) {
    return roles.find(uow, in.companyId(), in.id())
        .map(r -> new RoleDetails(r, roles.permissions(uow, in.companyId(), r.id())));
  }
}
