package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Public API of the staff module (docs/ARCHITECTURE.md §37), published in the
 * ServiceRegistry: employees as sales read them (who a sale is allocated to,
 * §33.11) and their commission plans, read in the caller's transaction. No
 * permission is checked: the calling module checked its own.
 */
public interface StaffApi {

  /** The company's live employees with these ids, enabled or not, by id; an unknown one is absent. */
  Map<Long, Employee> employees(UnitOfWork uow, long companyId, Collection<Long> ids);

  /** The user's own enabled employee in the company, if they have one: a new invoice's default sales staff. */
  Optional<Long> ownEmployee(UnitOfWork uow, long companyId, long userId);

  /** The company's live commission plans with these ids and their enabled rates, by id. */
  Map<Long, PlanRates> commissionPlans(UnitOfWork uow, long companyId, Collection<Long> planIds);

  /** An employee as sales read them; commissionPlanId null: no plan. */
  record Employee(long id, String employeeNo, String name, boolean isEnabled, Long commissionPlanId) {
  }

  /** A plan's rates: the default, per product category, per product. */
  record PlanRates(long planId, BigDecimal defaultRate, Map<Long, BigDecimal> byCategory,
      Map<Long, BigDecimal> byProduct) {
  }
}
