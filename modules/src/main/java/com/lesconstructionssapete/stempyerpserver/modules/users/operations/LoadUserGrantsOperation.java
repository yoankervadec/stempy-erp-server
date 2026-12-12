package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.AccessRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.EffectivePermissions;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;

/**
 * What a user's roles and overrides give them in each company they belong to,
 * whether or not the membership (or the user) is enabled now: what whoever
 * controls the account could get, once it is enabled again.
 */
public class LoadUserGrantsOperation implements Operation<Long, Map<Long, Set<String>>> {

  private final AccessRepository access;
  private final PermissionRegistry registry;

  public LoadUserGrantsOperation(AccessRepository access, PermissionRegistry registry) {
    this.access = access;
    this.registry = registry;
  }

  /** @param userId the account */
  @Override
  public Map<Long, Set<String>> execute(UnitOfWork uow, Long userId) {
    Map<Long, Set<String>> out = new TreeMap<>();
    for (long company : access.membershipCompanies(uow, userId)) {
      out.put(company, EffectivePermissions.compute(access.roleGrants(uow, userId, company),
          access.overrides(uow, userId, company), registry.backOfficeNames()));
    }
    return out;
  }
}
