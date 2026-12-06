package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The user's own enabled sales staff record in the company, if any (§33.11): a new invoice's default. */
public class FindOwnSalesStaffOperation implements Operation<FindOwnSalesStaffOperation.Input, Optional<Long>> {

  public record Input(long companyId, long userId) {
  }

  private final SalesStaffRepository staff;

  public FindOwnSalesStaffOperation(SalesStaffRepository staff) {
    this.staff = staff;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Input in) {
    return staff.staffOfUser(uow, in.companyId(), in.userId());
  }
}
