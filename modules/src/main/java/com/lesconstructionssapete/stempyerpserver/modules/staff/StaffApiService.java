package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindEmployeesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.FindOwnEmployeeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.operations.LoadCommissionPlansOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** StaffApi as published. */
class StaffApiService implements StaffApi {

  private final FindEmployeesOperation findEmployees;
  private final FindOwnEmployeeOperation findOwnEmployee;
  private final LoadCommissionPlansOperation loadPlans;

  StaffApiService(FindEmployeesOperation findEmployees, FindOwnEmployeeOperation findOwnEmployee,
      LoadCommissionPlansOperation loadPlans) {
    this.findEmployees = findEmployees;
    this.findOwnEmployee = findOwnEmployee;
    this.loadPlans = loadPlans;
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
}
