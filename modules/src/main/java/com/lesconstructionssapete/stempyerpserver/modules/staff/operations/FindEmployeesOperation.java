package com.lesconstructionssapete.stempyerpserver.modules.staff.operations;

import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.Employee;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live employees with these ids, by id (§37). */
public class FindEmployeesOperation implements Operation<FindEmployeesOperation.Input, Map<Long, Employee>> {

  public record Input(long companyId, Collection<Long> ids) {
  }

  private final StaffRepository staff;

  public FindEmployeesOperation(StaffRepository staff) {
    this.staff = staff;
  }

  @Override
  public Map<Long, Employee> execute(UnitOfWork uow, Input in) {
    return staff.employees(uow, in.companyId(), in.ids());
  }
}
