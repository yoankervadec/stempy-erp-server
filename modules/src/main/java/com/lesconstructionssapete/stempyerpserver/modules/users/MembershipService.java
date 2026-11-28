package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.MemberView;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ListMembersOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.LockAccessOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SnapshotAccessOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.UpdateMemberOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.security.CachedCompanyAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR for who may work in the request's company, with what
 * (docs/ARCHITECTURE.md §16.15): memberships, role assignments and
 * overrides. Another company's members are out of reach: switch company
 * (X-Company-Id) to manage them.
 *
 * Whatever a change adds to the member's permissions here must be held by
 * the acting user here, and the company can't be left without anyone holding
 * users.access.manage (AccessChecks).
 */
public class MembershipService {

  public static final String READ = "users.access.read";
  public static final String MANAGE = "users.access.manage";

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final PermissionRegistry registry;
  private final CachedCompanyAccess cache;
  private final Clock clock;
  private final LockAccessOperation lock;
  private final SnapshotAccessOperation snapshot;
  private final ListMembersOperation listMembers;
  private final UpdateMemberOperation updateMember;

  public MembershipService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, PermissionRegistry registry,
      CachedCompanyAccess cache, Clock clock, LockAccessOperation lock, SnapshotAccessOperation snapshot,
      ListMembersOperation listMembers, UpdateMemberOperation updateMember) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.registry = registry;
    this.cache = cache;
    this.clock = clock;
    this.lock = lock;
    this.snapshot = snapshot;
    this.listMembers = listMembers;
    this.updateMember = updateMember;
  }

  public List<MemberView> list(RequestContext rc) {
    permissions.require(rc, READ);
    return uowFactory.executeReadOnly(uow -> listMembers.execute(uow,
        new ListMembersOperation.Input(rc.companyId(), null)));
  }

  public MemberView get(RequestContext rc, long userId) {
    permissions.require(rc, READ);
    return read(rc, userId);
  }

  /** {isEnabled?, roles?, overrides?}: each part given replaces what is stored. Answers like get. */
  public MemberView put(RequestContext rc, long userId, JsonNode body) {
    permissions.require(rc, MANAGE);
    AccessForms.MemberResult form = AccessForms.member(body, registry.names());
    Instant now = clock.instant();
    long company = rc.companyId();
    uowFactory.run(uow -> {
      lock.execute(uow, null);
      AccessSnapshot before = snapshot.execute(uow, new SnapshotAccessOperation.Input(Set.of(company)));
      updateMember.execute(uow, new UpdateMemberOperation.Input(company, userId, form.isEnabled(), form.roles(),
          form.overrides(), rc.userId(), rc.requestId(), now));
      AccessSnapshot after = snapshot.execute(uow, new SnapshotAccessOperation.Input(Set.of(company)));
      Set<String> added = new TreeSet<>(after.of(company, userId));
      added.removeAll(before.of(company, userId));
      AccessChecks.requireHeld(before.of(company, rc.userId()), added);
      AccessChecks.requireNoSelfGain(before, after, rc.userId());
      AccessChecks.requireManagerRemains(before, after);
    });
    cache.invalidateUser(userId);
    return read(rc, userId);
  }

  private MemberView read(RequestContext rc, long userId) {
    return uowFactory.executeReadOnly(uow -> listMembers.execute(uow,
        new ListMembersOperation.Input(rc.companyId(), userId))).stream().findFirst()
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND",
            "User " + userId + " is not a member of this company"));
  }
}
