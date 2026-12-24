package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Limits;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.Employee;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.PlanRates;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;

/**
 * What the staff module reads beyond the generic routes (docs/ARCHITECTURE.md
 * §37): employees and plans' rates, as other modules ask for them, and an
 * employee's PIN and POS permissions. No rules.
 */
public class StaffRepository {

  /** The company's live employees with these ids. */
  public Map<Long, Employee> employees(UnitOfWork uow, long companyId, Collection<Long> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    Map<Long, Employee> out = new HashMap<>();
    Select.from(com.lesconstructionssapete.stempyerpserver.modules.staff.Employee.DEF)
        .where(com.lesconstructionssapete.stempyerpserver.modules.staff.Employee.DEF.id().in(ids)).list(uow, companyId)
        .forEach(e -> out.put(e.id(),
            new Employee(e.id(), com.lesconstructionssapete.stempyerpserver.modules.staff.Employee.EMPLOYEE_NO.get(e),
                com.lesconstructionssapete.stempyerpserver.modules.staff.Employee.NAME.get(e),
                Boolean.TRUE
                    .equals(com.lesconstructionssapete.stempyerpserver.modules.staff.Employee.IS_ENABLED.get(e)),
                com.lesconstructionssapete.stempyerpserver.modules.staff.Employee.COMMISSION_PLAN_ID.get(e))));
    return out;
  }

  /** The user's own enabled employee in the company, if they have one. */
  public Optional<Long> employeeOfUser(UnitOfWork uow, long companyId, long userId) {
    return Select.from(com.lesconstructionssapete.stempyerpserver.modules.staff.Employee.DEF)
        .where(com.lesconstructionssapete.stempyerpserver.modules.staff.Employee.USER_ID.eq(userId))
        .where(com.lesconstructionssapete.stempyerpserver.modules.staff.Employee.IS_ENABLED.eq(true))
        .first(uow, companyId, com.lesconstructionssapete.stempyerpserver.modules.staff.Employee.DEF.id());
  }

  /** The live plans with these ids and their live, enabled rates. */
  public Map<Long, PlanRates> plans(UnitOfWork uow, long companyId, Collection<Long> planIds) {
    if (planIds.isEmpty()) {
      return Map.of();
    }
    Map<Long, PlanRates> out = new LinkedHashMap<>();
    Select.from(CommissionPlan.DEF).where(CommissionPlan.DEF.id().in(planIds)).list(uow, companyId)
        .forEach(p -> out.put(p.id(), new PlanRates(p.id(), CommissionPlan.DEFAULT_RATE_PERCENT.get(p),
            new HashMap<>(), new HashMap<>())));
    if (out.isEmpty()) {
      return out;
    }
    Select.from(CommissionPlanRate.DEF).where(CommissionPlanRate.PLAN_ID.in(out.keySet()))
        .where(CommissionPlanRate.IS_ENABLED.eq(true)).list(uow, companyId).forEach(r -> {
          PlanRates p = out.get(CommissionPlanRate.PLAN_ID.get(r));
          Long productId = CommissionPlanRate.PRODUCT_ID.get(r);
          Long categoryId = CommissionPlanRate.PRODUCT_CATEGORY_ID.get(r);
          if (productId != null) {
            p.byProduct().put(productId, CommissionPlanRate.RATE_PERCENT.get(r));
          } else if (categoryId != null) {
            p.byCategory().put(categoryId, CommissionPlanRate.RATE_PERCENT.get(r));
          }
        });
    return out;
  }

  /** The live, enabled employees who may work at the site, by name (as posGrant reads "may work"). */
  public List<Employee> employeesAt(UnitOfWork uow, long companyId, long siteId) {
    return Jdbc.queryList(uow, """
        SELECT e.id, e.employee_no, e.name, e.commission_plan_id
        FROM employees e
        WHERE e.company_id = ? AND e.is_enabled AND e.deleted_at IS NULL
          AND (e.home_site_id = ? OR EXISTS (SELECT 1 FROM employee_sites s
            WHERE s.company_id = e.company_id AND s.employee_id = e.id AND s.site_id = ?
              AND s.is_enabled AND s.deleted_at IS NULL))
        ORDER BY e.name, e.id""",
        rs -> new Employee(rs.getLong(1), rs.getString(2), rs.getString(3), true, rs.getObject(4, Long.class)),
        companyId, siteId, siteId);
  }

  // ---- PIN and POS permissions (§37.2) ----

  /** A live employee, locked for a PIN change. */
  public record LockedEmployee(long id, String employeeNo, Instant pinSetAt) {
  }

  /**
   * An employee found by staff ID for a PIN check.
   *
   * @param pinHash     null: no PIN
   * @param worksAtSite the site is their home store or an enabled line of their
   *                    stores
   */
  public record PinCandidate(long id, String employeeNo, String name, boolean isEnabled, String pinHash,
      boolean worksAtSite) {
    @Override
    public String toString() {
      return "PinCandidate[id=" + id + ", employeeNo=" + employeeNo + "]";
    }
  }

  /** What an employee's POS role gives, and which role it is. */
  /**
   * @param limits what the role may take off a price (§32.7); every limit for
   *               allPermissions
   */
  public record PosGrant(long roleId, String roleCode, String roleName, boolean allPermissions,
      Set<String> permissions, Limits limits) {
  }

  public Optional<LockedEmployee> lockEmployee(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT id, employee_no, pin_set_at FROM employees
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL
        FOR UPDATE""",
        rs -> new LockedEmployee(rs.getLong("id"), rs.getString("employee_no"), Timestamps.read(rs, "pin_set_at")),
        companyId, id);
  }

  /**
   * Sets (or, with nulls, clears) the PIN; a change of the record: the version
   * moves.
   */
  public void setPin(UnitOfWork uow, long companyId, long id, String pinHash, Instant pinSetAt, long userId,
      Instant now) {
    Jdbc.update(uow, """
        UPDATE employees
        SET pin_hash = ?, pin_set_at = ?, version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL""",
        pinHash, pinSetAt, now, userId, companyId, id);
  }

  /**
   * A stronger hash of the same PIN, if it is still the one checked: not a change
   * (no version, no audit).
   */
  public void upgradePinHash(UnitOfWork uow, long companyId, long id, String oldHash, String newHash) {
    Jdbc.update(uow, "UPDATE employees SET pin_hash = ? WHERE company_id = ? AND id = ? AND pin_hash = ?",
        newHash, companyId, id, oldHash);
  }

  public Optional<PinCandidate> pinCandidate(UnitOfWork uow, long companyId, String employeeNo, long siteId) {
    return Jdbc.queryFirst(uow, """
        SELECT e.id, e.employee_no, e.name, e.is_enabled, e.pin_hash,
          (e.home_site_id = ? OR EXISTS (SELECT 1 FROM employee_sites s
            WHERE s.company_id = e.company_id AND s.employee_id = e.id AND s.site_id = ?
              AND s.is_enabled AND s.deleted_at IS NULL)) AS works_at_site
        FROM employees e
        WHERE e.company_id = ? AND e.employee_no = ? AND e.deleted_at IS NULL""",
        rs -> new PinCandidate(rs.getLong("id"), rs.getString("employee_no"), rs.getString("name"),
            rs.getBoolean("is_enabled"), rs.getString("pin_hash"), rs.getBoolean("works_at_site")),
        siteId, siteId, companyId, employeeNo);
  }

  /**
   * Empty when the employee is disabled or gone, or has no POS role, or it is
   * disabled, or they may not work at the site (their home store, or an
   * enabled line of their stores).
   */
  public Optional<PosGrant> posGrant(UnitOfWork uow, long companyId, long employeeId, long siteId) {
    record Role(long id, String code, String name, boolean all, Limits limits) {
    }
    return Jdbc.queryFirst(uow, """
        SELECT r.id, r.code, r.name, r.all_permissions, r.max_line_discount_percent,
               r.max_document_discount_percent, r.may_override_price, r.max_price_override_percent,
               r.may_sell_below_cost
        FROM employees e
        JOIN pos_roles r ON r.company_id = e.company_id AND r.id = e.pos_role_id
        WHERE e.company_id = ? AND e.id = ? AND e.is_enabled AND e.deleted_at IS NULL
          AND r.is_enabled AND r.deleted_at IS NULL
          AND (e.home_site_id = ? OR EXISTS (SELECT 1 FROM employee_sites s
            WHERE s.company_id = e.company_id AND s.employee_id = e.id AND s.site_id = ?
              AND s.is_enabled AND s.deleted_at IS NULL))""",
        rs -> new Role(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getBoolean(4)
            ? Limits.UNLIMITED
            : new Limits(false, rs.getBigDecimal(5), rs.getBigDecimal(6), rs.getBoolean(7), rs.getBigDecimal(8),
                rs.getBoolean(9), false, false)),
        companyId, employeeId, siteId, siteId)
        .map(r -> new PosGrant(r.id(), r.code(), r.name(), r.all(), r.all() ? Set.of()
            : new TreeSet<>(
                Jdbc.queryList(uow,
                    "SELECT permission FROM pos_role_permissions WHERE company_id = ? AND pos_role_id = ?",
                    rs -> rs.getString(1), companyId, r.id())),
            r.limits()));
  }
}
