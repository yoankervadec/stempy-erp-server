package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.Employee;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.PlanRates;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What the staff module reads beyond the generic routes (docs/ARCHITECTURE.md
 * §37): employees and plans' rates, as other modules ask for them. No rules.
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
}
