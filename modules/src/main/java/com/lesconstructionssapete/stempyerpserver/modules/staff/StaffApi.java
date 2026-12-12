package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Public API of the staff module (docs/ARCHITECTURE.md §37), published in the
 * ServiceRegistry: employees as sales read them (who a sale is allocated to,
 * §33.11) and their commission plans; an employee's PIN and POS permissions,
 * for the POS sign-in (§37.2). Read in the caller's transaction. No permission
 * is checked: the calling module checked its own.
 */
public interface StaffApi {

  /** The company's live employees with these ids, enabled or not, by id; an unknown one is absent. */
  Map<Long, Employee> employees(UnitOfWork uow, long companyId, Collection<Long> ids);

  /** The user's own enabled employee in the company, if they have one: a new invoice's default sales staff. */
  Optional<Long> ownEmployee(UnitOfWork uow, long companyId, long userId);

  /** The company's live commission plans with these ids and their enabled rates, by id. */
  Map<Long, PlanRates> commissionPlans(UnitOfWork uow, long companyId, Collection<Long> planIds);

  /**
   * The employee with this staff ID (case aside), with their POS permissions,
   * when they are enabled, have a PIN and it matches, may work at the site
   * (their home store, or an enabled line of their stores) and hold an
   * enabled POS role. Empty on any failure, so nothing says which. Throttled
   * per company and staff ID as logins are: each check counts until one
   * succeeds, and past the limit it throws 429 LOGIN_RATE_LIMITED.
   *
   * @param pin wiped by the caller, not here
   */
  Optional<PosEmployee> checkPin(UnitOfWork uow, long companyId, String employeeNo, char[] pin, long siteId);

  /**
   * The POS permissions an employee holds now at the site (every declared POS
   * permission for an allPermissions role): empty when the employee or their
   * POS role is disabled, they have none, or they may not work there. Checked
   * on each request of a POS session (§37.6).
   */
  Set<String> posPermissions(UnitOfWork uow, long companyId, long employeeId, long siteId);

  /**
   * Records on the employee's history that they signed in to the POS
   * (POS_SIGNED_IN, §37.6), with the workstation.
   *
   * @param userId the store account that opened the POS session
   */
  void recordPosSignIn(UnitOfWork uow, long companyId, long employeeId, long workstationId, long userId,
      String requestId, Instant now);

  /** An employee signed in to the POS: who they are, their POS role and what it gives. */
  record PosEmployee(long id, String employeeNo, String name, PosRoleRef posRole, Set<String> permissions) {
  }

  /** A POS role, as the POS shows it. */
  record PosRoleRef(long id, String code, String name) {
  }

  /** An employee as sales read them; commissionPlanId null: no plan. */
  record Employee(long id, String employeeNo, String name, boolean isEnabled, Long commissionPlanId) {
  }

  /** A plan's rates: the default, per product category, per product. */
  record PlanRates(long planId, BigDecimal defaultRate, Map<Long, BigDecimal> byCategory,
      Map<Long, BigDecimal> byProduct) {
  }
}
