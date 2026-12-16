package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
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

/**
 * What the staff module reads beyond the generic routes (docs/ARCHITECTURE.md
 * §37): employees and plans' rates, as other modules ask for them, and an
 * employee's PIN and POS permissions. No rules.
 */
public class StaffRepository {

  private static String marks(int n) {
    return String.join(", ", Collections.nCopies(n, "?"));
  }

  /** The company's live employees with these ids. */
  public Map<Long, Employee> employees(UnitOfWork uow, long companyId, Collection<Long> ids) {
    if (ids.isEmpty()) {
      return Map.of();
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(ids);
    Map<Long, Employee> out = new HashMap<>();
    Jdbc.queryList(uow, "SELECT id, employee_no, name, is_enabled, commission_plan_id FROM employees"
        + " WHERE company_id = ? AND deleted_at IS NULL AND id IN (" + marks(ids.size()) + ")",
        rs -> new Employee(rs.getLong("id"), rs.getString("employee_no"), rs.getString("name"),
            rs.getBoolean("is_enabled"), rs.getObject("commission_plan_id", Long.class)),
        params.toArray()).forEach(e -> out.put(e.id(), e));
    return out;
  }

  /** The user's own enabled employee in the company, if they have one. */
  public Optional<Long> employeeOfUser(UnitOfWork uow, long companyId, long userId) {
    return Jdbc.queryFirst(uow, """
        SELECT id FROM employees WHERE company_id = ? AND user_id = ? AND is_enabled AND deleted_at IS NULL""",
        rs -> rs.getLong(1), companyId, userId);
  }

  /** The live plans with these ids and their live, enabled rates. */
  public Map<Long, PlanRates> plans(UnitOfWork uow, long companyId, Collection<Long> planIds) {
    if (planIds.isEmpty()) {
      return Map.of();
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(planIds);
    Map<Long, PlanRates> out = new LinkedHashMap<>();
    Jdbc.queryList(uow, "SELECT id, default_rate_percent FROM commission_plans"
        + " WHERE company_id = ? AND deleted_at IS NULL AND id IN (" + marks(planIds.size()) + ")",
        rs -> new PlanRates(rs.getLong(1), rs.getBigDecimal(2), new HashMap<>(), new HashMap<>()),
        params.toArray()).forEach(p -> out.put(p.planId(), p));
    if (out.isEmpty()) {
      return out;
    }
    record Rate(long planId, Long categoryId, Long productId, BigDecimal rate) {
    }
    Jdbc.queryList(uow, "SELECT plan_id, product_category_id, product_id, rate_percent FROM commission_plan_rates"
        + " WHERE deleted_at IS NULL AND is_enabled AND plan_id IN (" + marks(out.size()) + ")",
        rs -> new Rate(rs.getLong(1), rs.getObject(2, Long.class), rs.getObject(3, Long.class), rs.getBigDecimal(4)),
        out.keySet().toArray()).forEach(r -> {
          PlanRates p = out.get(r.planId());
          if (r.productId() != null) {
            p.byProduct().put(r.productId(), r.rate());
          } else if (r.categoryId() != null) {
            p.byCategory().put(r.categoryId(), r.rate());
          }
        });
    return out;
  }

  // ---- PIN and POS permissions (§37.2) ----

  /** A live employee, locked for a PIN change. */
  public record LockedEmployee(long id, String employeeNo, Instant pinSetAt) {
  }

  /**
   * An employee found by staff ID for a PIN check.
   *
   * @param pinHash     null: no PIN
   * @param worksAtSite the site is their home store or an enabled line of their stores
   */
  public record PinCandidate(long id, String employeeNo, String name, boolean isEnabled, String pinHash,
      boolean worksAtSite) {
    @Override
    public String toString() {
      return "PinCandidate[id=" + id + ", employeeNo=" + employeeNo + "]";
    }
  }

  /** What an employee's POS role gives, and which role it is. */
  /** @param limits what the role may take off a price (§32.7); every limit for allPermissions */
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

  /** Sets (or, with nulls, clears) the PIN; a change of the record: the version moves. */
  public void setPin(UnitOfWork uow, long companyId, long id, String pinHash, Instant pinSetAt, long userId,
      Instant now) {
    Jdbc.update(uow, """
        UPDATE employees
        SET pin_hash = ?, pin_set_at = ?, version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL""",
        pinHash, pinSetAt, now, userId, companyId, id);
  }

  /** A stronger hash of the same PIN, if it is still the one checked: not a change (no version, no audit). */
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
                rs.getBoolean(9), false, false)), companyId, employeeId, siteId, siteId)
        .map(r -> new PosGrant(r.id(), r.code(), r.name(), r.all(), r.all() ? Set.of() : new TreeSet<>(
            Jdbc.queryList(uow, "SELECT permission FROM pos_role_permissions WHERE company_id = ? AND pos_role_id = ?",
                rs -> rs.getString(1), companyId, r.id())), r.limits()));
  }
}
