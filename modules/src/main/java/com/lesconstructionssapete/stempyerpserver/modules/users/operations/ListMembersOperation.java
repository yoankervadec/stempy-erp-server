package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.AccessRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.AccessRepository.MemberRow;
import com.lesconstructionssapete.stempyerpserver.modules.users.EffectivePermissions;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.MemberView;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;

/**
 * The company's members (live users with a membership, enabled or not) with
 * their roles, overrides and resulting permissions there, by user number; or
 * just one of them.
 */
public class ListMembersOperation implements Operation<ListMembersOperation.Input, List<MemberView>> {

  /** @param userId null: every member */
  public record Input(long companyId, Long userId) {
  }

  private final AccessRepository access;
  private final PermissionRegistry registry;

  public ListMembersOperation(AccessRepository access, PermissionRegistry registry) {
    this.access = access;
    this.registry = registry;
  }

  @Override
  public List<MemberView> execute(UnitOfWork uow, Input in) {
    List<MemberRow> rows = in.userId() == null ? access.members(uow, in.companyId())
        : access.member(uow, in.companyId(), in.userId()).map(List::of).orElse(List.of());
    List<MemberView> out = new ArrayList<>();
    for (MemberRow m : rows) {
      List<String> permissions = !(m.isEnabled() && m.userEnabled()) ? List.of()
          : new ArrayList<>(new TreeSet<>(EffectivePermissions.compute(
              access.roleGrants(uow, m.userId(), in.companyId()),
              access.overrides(uow, m.userId(), in.companyId()), registry.backOfficeNames())));
      out.add(new MemberView(in.companyId(), m.userId(), m.userNo(), m.name(), m.userEnabled(), m.isEnabled(),
          access.roles(uow, m.userId(), in.companyId()), access.overrideEffects(uow, m.userId(), in.companyId()),
          permissions));
    }
    return out;
  }
}
