package com.lesconstructionssapete.stempyerpserver.modules.staff.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The user's own enabled employee in the company, if any (§37): a new invoice's default sales staff. */
public class FindOwnEmployeeOperation implements Operation<FindOwnEmployeeOperation.Input, Optional<Long>> {

  public record Input(long companyId, long userId) {
  }

  private final StaffRepository staff;

  public FindOwnEmployeeOperation(StaffRepository staff) {
    this.staff = staff;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Input in) {
    return staff.employeeOfUser(uow, in.companyId(), in.userId());
  }
}
