package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.util.Collection;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository.PinCandidate;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindEmployeesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindOwnEmployeeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindPinCandidateOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.LoadCommissionPlansOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.LoadPosGrantOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.UpgradePinHashOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.LoginThrottle;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;

/** StaffApi as published. */
class StaffApiService implements StaffApi {

  private final FindEmployeesOperation findEmployees;
  private final FindOwnEmployeeOperation findOwnEmployee;
  private final LoadCommissionPlansOperation loadPlans;
  private final FindPinCandidateOperation findPinCandidate;
  private final UpgradePinHashOperation upgradePinHash;
  private final LoadPosGrantOperation loadPosGrant;
  private final PermissionRegistry registry;
  private final PasswordHasher hasher;
  private final LoginThrottle throttle;
  /** Verified against when there is no PIN to check, so a check takes as long either way. */
  private final String dummyHash;

  StaffApiService(FindEmployeesOperation findEmployees, FindOwnEmployeeOperation findOwnEmployee,
      LoadCommissionPlansOperation loadPlans, FindPinCandidateOperation findPinCandidate,
      UpgradePinHashOperation upgradePinHash, LoadPosGrantOperation loadPosGrant, PermissionRegistry registry,
      PasswordHasher hasher, LoginThrottle throttle) {
    this.findEmployees = findEmployees;
    this.findOwnEmployee = findOwnEmployee;
    this.loadPlans = loadPlans;
    this.findPinCandidate = findPinCandidate;
    this.upgradePinHash = upgradePinHash;
    this.loadPosGrant = loadPosGrant;
    this.registry = registry;
    this.hasher = hasher;
    this.throttle = throttle;
    this.dummyHash = hasher.hash("00000000".toCharArray());
  }

  @Override
  public Map<Long, Employee> employees(UnitOfWork uow, long companyId, Collection<Long> ids) {
    return ids.isEmpty() ? Map.of() : findEmployees.execute(uow, new FindEmployeesOperation.Input(companyId, ids));
  }

  @Override
  public Optional<Long> ownEmployee(UnitOfWork uow, long companyId, long userId) {
    return findOwnEmployee.execute(uow, new FindOwnEmployeeOperation.Input(companyId, userId));
  }

  @Override
  public Map<Long, PlanRates> commissionPlans(UnitOfWork uow, long companyId, Collection<Long> planIds) {
    return planIds.isEmpty() ? Map.of()
        : loadPlans.execute(uow, new LoadCommissionPlansOperation.Input(companyId, planIds));
  }

  @Override
  public Optional<PosEmployee> checkPin(UnitOfWork uow, long companyId, String employeeNo, char[] pin,
      long siteId) {
    String no = employeeNo == null ? "" : employeeNo.strip().toUpperCase(Locale.ROOT);
    String throttleKey = "pin|" + companyId + "|" + no;
    throttle.reserve(throttleKey); // counted before the check, so parallel guesses stop at the limit
    Optional<PinCandidate> found = no.isEmpty() ? Optional.empty()
        : findPinCandidate.execute(uow, new FindPinCandidateOperation.Input(companyId, no, siteId));
    String hash = found.map(PinCandidate::pinHash).orElse(null);
    boolean matches = hasher.verify(pin, hash != null ? hash : dummyHash) && hash != null;
    if (!matches || !found.get().isEnabled() || !found.get().worksAtSite()) {
      return Optional.empty();
    }
    PinCandidate employee = found.get();
    Set<String> permissions = posPermissions(uow, companyId, employee.id());
    if (permissions.isEmpty()) {
      return Optional.empty(); // no POS role, a disabled one, or one that gives nothing
    }
    if (hasher.needsRehash(hash)) {
      upgradePinHash.execute(uow, new UpgradePinHashOperation.Input(companyId, employee.id(), hash,
          hasher.hash(pin)));
    }
    throttle.recordSuccess(throttleKey);
    return Optional.of(new PosEmployee(employee.id(), employee.employeeNo(), employee.name(), permissions));
  }

  @Override
  public Set<String> posPermissions(UnitOfWork uow, long companyId, long employeeId) {
    return loadPosGrant.execute(uow, new LoadPosGrantOperation.Input(companyId, employeeId))
        .map(g -> {
          Set<String> out = new TreeSet<>(g.allPermissions() ? registry.posNames() : g.permissions());
          out.retainAll(registry.posNames());
          return Set.copyOf(out);
        })
        .orElse(Set.of());
  }
}
