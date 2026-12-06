package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.StaffRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live sales staff with these ids, by id (§33.11). */
public class FindSalesStaffOperation implements Operation<FindSalesStaffOperation.Input, Map<Long, StaffRow>> {

  public record Input(long companyId, Set<Long> ids) {
  }

  private final SalesStaffRepository staff;

  public FindSalesStaffOperation(SalesStaffRepository staff) {
    this.staff = staff;
  }

  @Override
  public Map<Long, StaffRow> execute(UnitOfWork uow, Input in) {
    return staff.staff(uow, in.companyId(), in.ids());
  }
}
