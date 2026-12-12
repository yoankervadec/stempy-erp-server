package com.lesconstructionssapete.stempyerpserver.modules.users.operations;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.users.AccessRepository;
import com.lesconstructionssapete.stempyerpserver.modules.users.AccessSnapshot;
import com.lesconstructionssapete.stempyerpserver.modules.users.EffectivePermissions;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;

/**
 * The effective permissions of everyone who can work in these companies now
 * (AccessSnapshot). Two queries per member: fine for the handful of companies
 * and users of an install, and only access changes take one.
 */
public class SnapshotAccessOperation implements Operation<SnapshotAccessOperation.Input, AccessSnapshot> {

  public record Input(Set<Long> companyIds) {
  }

  private final AccessRepository access;
  private final PermissionRegistry registry;

  public SnapshotAccessOperation(AccessRepository access, PermissionRegistry registry) {
    this.access = access;
    this.registry = registry;
  }

  @Override
  public AccessSnapshot execute(UnitOfWork uow, Input in) {
    Set<String> declared = registry.backOfficeNames();
    Map<Long, Map<Long, Set<String>>> out = new HashMap<>();
    for (long company : in.companyIds()) {
      Map<Long, Set<String>> members = new HashMap<>();
      for (long user : access.activeMemberIds(uow, company)) {
        members.put(user, EffectivePermissions.compute(access.roleGrants(uow, user, company),
            access.overrides(uow, user, company), declared));
      }
      out.put(company, members);
    }
    return new AccessSnapshot(out);
  }
}
