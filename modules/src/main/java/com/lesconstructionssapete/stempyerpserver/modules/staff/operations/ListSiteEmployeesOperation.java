package com.lesconstructionssapete.stempyerpserver.modules.staff.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.Employee;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The enabled employees who may work at a site, by name. */
public class ListSiteEmployeesOperation implements Operation<ListSiteEmployeesOperation.Input, List<Employee>> {

  public record Input(long companyId, long siteId) {
  }

  private final StaffRepository repository;

  public ListSiteEmployeesOperation(StaffRepository repository) {
    this.repository = repository;
  }

  @Override
  public List<Employee> execute(UnitOfWork uow, Input in) {
    return repository.employeesAt(uow, in.companyId(), in.siteId());
  }
}
