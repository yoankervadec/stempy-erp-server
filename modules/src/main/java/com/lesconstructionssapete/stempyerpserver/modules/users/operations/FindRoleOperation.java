package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository.StoredRole;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live role, its stored permissions and the companies where someone holds it. */
public class FindRoleOperation implements Operation<Long, Optional<FindRoleOperation.RoleDetails>> {

  /**
   * @param permissions as stored, sorted (may include names no longer declared)
   * @param companies   where someone holds the role, enabled membership or not
   */
  public record RoleDetails(StoredRole role, Set<String> permissions, Set<Long> companies) {
  }

  private final RoleRepository roles;

  public FindRoleOperation(RoleRepository roles) {
    this.roles = roles;
  }

  @Override
  public Optional<RoleDetails> execute(UnitOfWork uow, Long id) {
    return roles.find(uow, id)
        .map(r -> new RoleDetails(r, roles.permissions(uow, r.id()), roles.companiesUsing(uow, r.id())));
  }
}
