package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository.RoleRef;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.MemberView;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindCompaniesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindRolesByCodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ListMembersOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.LockAccessOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SnapshotAccessOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.UpdateMemberOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ForbiddenException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.CachedCompanyAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR for access changes to one user in several companies at once
 * (docs/ARCHITECTURE.md §16.2): roles are each company's own, so "accountant in
 * companies 2, 3 and 4" is one assignment per company, of the role with the
 * same code. Each action runs as one transaction and leaves ordinary
 * per-company rows, audited in each company (UpdateMemberOperation).
 *
 * <ul>
 * <li><b>assignRole</b>: give the role with this code in each company, on
 * top of the user's other roles there.</li>
 * <li><b>copyAccess</b>: make the user's roles (by code) and overrides in
 * each target company those they have in the source company. The membership's
 * enabled flag is not copied; a new membership starts enabled.</li>
 * </ul>
 *
 * The request's company plays no part. In each company it touches, the
 * acting user needs users.access.manage (users.access.read in the company
 * copied from), or must be an install administrator: someone holding that
 * permission in the SYSTEM company. What the change adds in a company must
 * be held by the acting user there, or in the SYSTEM company for an install
 * administrator; and the other AccessChecks hold in every company touched.
 */
public class CrossCompanyAccessService {

  private final UnitOfWorkFactory uowFactory;
  private final PermissionRegistry registry;
  private final CachedCompanyAccess cache;
  private final Clock clock;
  private final LockAccessOperation lock;
  private final SnapshotAccessOperation snapshot;
  private final FindCompaniesOperation findCompanies;
  private final FindRolesByCodeOperation findRoles;
  private final ListMembersOperation listMembers;
  private final UpdateMemberOperation updateMember;

  public CrossCompanyAccessService(UnitOfWorkFactory uowFactory, PermissionRegistry registry,
      CachedCompanyAccess cache, Clock clock, LockAccessOperation lock, SnapshotAccessOperation snapshot,
      FindCompaniesOperation findCompanies, FindRolesByCodeOperation findRoles, ListMembersOperation listMembers,
      UpdateMemberOperation updateMember) {
    this.uowFactory = uowFactory;
    this.registry = registry;
    this.cache = cache;
    this.clock = clock;
    this.lock = lock;
    this.snapshot = snapshot;
    this.findCompanies = findCompanies;
    this.findRoles = findRoles;
    this.listMembers = listMembers;
    this.updateMember = updateMember;
  }

  /** {role, companies}. Answers the user's membership in each company, by company id. */
  public List<MemberView> assignRole(RequestContext rc, long userId, JsonNode body) {
    AccessForms.AssignRoleResult form = AccessForms.assignRole(body);
    Instant now = clock.instant();
    return change(rc, userId, "companies", form.companies(), Set.of(), uow -> {
      requireRole(uow, form.role(), form.companies(), "role");
      Map<Long, UpdateMemberOperation.Input> changes = new TreeMap<>();
      for (long company : form.companies()) {
        Set<String> roles = new LinkedHashSet<>(roleCodes(member(uow, company, userId)));
        roles.add(form.role());
        changes.put(company, input(rc, now, company, userId, roles, null));
      }
      return changes;
    });
  }

  /** {from, to}. Answers the user's membership in each target company, by company id. */
  public List<MemberView> copyAccess(RequestContext rc, long userId, JsonNode body) {
    AccessForms.CopyAccessResult form = AccessForms.copyAccess(body);
    Instant now = clock.instant();
    return change(rc, userId, "to", form.to(), Set.of(form.from()), uow -> {
      MemberView source = member(uow, form.from(), userId);
      if (source == null) {
        throw ValidationFailedException.field("from", "NOT_A_MEMBER",
            "user " + userId + " is not a member of company " + form.from(),
            Validation.params("user", userId, "company", form.from()));
      }
      Set<String> roles = new LinkedHashSet<>(roleCodes(source));
      Map<String, OverrideEffect> overrides = new TreeMap<>();
      // As everywhere: a stored name no module declares any more grants nothing, so it isn't carried over.
      source.overrides().forEach((p, e) -> {
        if (registry.contains(p)) {
          overrides.put(p, e);
        }
      });
      for (String role : roles) {
        requireRole(uow, role, form.to(), "to");
      }
      Map<Long, UpdateMemberOperation.Input> changes = new TreeMap<>();
      for (long company : form.to()) {
        changes.put(company, input(rc, now, company, userId, roles, overrides));
      }
      return changes;
    });
  }

  /**
   * Locks, checks the companies and the acting user's authority, applies
   * {@code plan}'s changes and checks the result, all in one transaction.
   *
   * @param targetField the body's field naming {@code targets}, for errors
   * @param targets     the companies changed
   * @param sources     the companies only read (field "from")
   */
  private List<MemberView> change(RequestContext rc, long userId, String targetField, Set<Long> targets,
      Set<Long> sources,
      Function<UnitOfWork, Map<Long, UpdateMemberOperation.Input>> plan) {
    Set<Long> touched = new TreeSet<>(targets);
    touched.addAll(sources);
    Set<Long> snapshotted = new TreeSet<>(touched);
    snapshotted.add(SystemActor.COMPANY_ID);
    uowFactory.run(uow -> {
      lock.execute(uow, null);
      Set<Long> missing = new TreeSet<>(touched);
      missing.removeAll(findCompanies.execute(uow, touched));
      if (!missing.isEmpty()) {
        throw ValidationFailedException.field(sources.containsAll(missing) ? "from" : targetField,
            "COMPANY_NOT_FOUND", "no company " + join(missing),
            Validation.params("company", join(missing)));
      }
      AccessSnapshot before = snapshot.execute(uow, new SnapshotAccessOperation.Input(snapshotted));
      for (long company : sources) {
        authority(before, rc.userId(), company, MembershipService.READ);
      }
      Map<Long, Set<String>> held = new HashMap<>();
      for (long company : targets) {
        held.put(company, authority(before, rc.userId(), company, MembershipService.MANAGE));
      }

      plan.apply(uow).values().forEach(in -> updateMember.execute(uow, in));

      AccessSnapshot after = snapshot.execute(uow, new SnapshotAccessOperation.Input(snapshotted));
      for (long company : targets) {
        Set<String> added = new TreeSet<>(after.of(company, userId));
        added.removeAll(before.of(company, userId));
        AccessChecks.requireHeld(held.get(company), added);
      }
      AccessChecks.requireNoSelfGain(before, after, rc.userId());
      AccessChecks.requireManagerRemains(before, after);
    });
    cache.invalidateUser(userId);
    return uowFactory.executeReadOnly(uow -> {
      List<MemberView> out = new ArrayList<>();
      for (long company : targets) {
        MemberView m = member(uow, company, userId);
        if (m != null) {
          out.add(m);
        }
      }
      return out;
    });
  }

  /**
   * What the acting user may give in the company: their permissions there if
   * they hold {@code permission} there, plus their SYSTEM company's if they
   * hold it there (an install administrator). 403 CANNOT_MANAGE_COMPANY if
   * neither.
   */
  private static Set<String> authority(AccessSnapshot before, long actingUserId, long company, String permission) {
    Set<String> out = new TreeSet<>();
    Set<String> here = before.of(company, actingUserId);
    if (here.contains(permission)) {
      out.addAll(here);
    }
    Set<String> install = before.of(SystemActor.COMPANY_ID, actingUserId);
    if (install.contains(permission)) {
      out.addAll(install);
    }
    if (out.isEmpty()) {
      throw new ForbiddenException("CANNOT_MANAGE_COMPANY",
          "You need " + permission + " in company " + company + ", or in the SYSTEM company")
          .param("company", company).param("permission", permission);
    }
    return out;
  }

  /** 422 ROLE_NOT_FOUND on {@code field} unless every company has a live role with the code. */
  private void requireRole(UnitOfWork uow, String code, Set<Long> companies, String field) {
    Set<Long> without = new TreeSet<>();
    for (long company : companies) {
      if (findRoles.execute(uow, new FindRolesByCodeOperation.Input(company, Set.of(code))).isEmpty()) {
        without.add(company);
      }
    }
    if (!without.isEmpty()) {
      throw ValidationFailedException.field(field, "ROLE_NOT_FOUND",
          "no role with code " + code + " in company " + join(without),
          Validation.params("role", code, "company", join(without)));
    }
  }

  /** The user's membership of the company; null if none. */
  private MemberView member(UnitOfWork uow, long company, long userId) {
    return listMembers.execute(uow, new ListMembersOperation.Input(company, userId)).stream().findFirst()
        .orElse(null);
  }

  private static List<String> roleCodes(MemberView member) {
    return member == null ? List.of() : member.roles().stream().map(RoleRef::code).toList();
  }

  private static UpdateMemberOperation.Input input(RequestContext rc, Instant now, long company, long userId,
      Set<String> roles, Map<String, OverrideEffect> overrides) {
    return new UpdateMemberOperation.Input(company, userId, null, roles, overrides, rc.userId(), rc.requestId(), now);
  }

  private static String join(Set<Long> ids) {
    return String.join(", ", ids.stream().map(String::valueOf).toList());
  }
}
