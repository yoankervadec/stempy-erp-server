package com.lesconstructionssapete.stempyerpserver.modules.staff.operations;

import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.PosRoleRepository;
import com.lesconstructionssapete.stempyerpserver.modules.staff.PosRoleRepository.StoredPosRole;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live POS role of the company, with its stored permissions. */
public class FindPosRoleOperation
    implements Operation<FindPosRoleOperation.Input, Optional<FindPosRoleOperation.PosRoleDetails>> {

  public record Input(long companyId, long id) {
  }

  /** @param permissions as stored, sorted (may include names no longer declared) */
  public record PosRoleDetails(StoredPosRole role, Set<String> permissions) {
  }

  private final PosRoleRepository roles;

  public FindPosRoleOperation(PosRoleRepository roles) {
    this.roles = roles;
  }

  @Override
  public Optional<PosRoleDetails> execute(UnitOfWork uow, Input in) {
    return roles.find(uow, in.companyId(), in.id())
        .map(r -> new PosRoleDetails(r, roles.permissions(uow, in.companyId(), r.id())));
  }
}
