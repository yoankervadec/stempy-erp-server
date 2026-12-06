package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.PlanRates;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live commission plans with these ids and their rates, by id (§33.11). */
public class LoadCommissionPlansOperation implements Operation<LoadCommissionPlansOperation.Input,
    Map<Long, PlanRates>> {

  public record Input(long companyId, Set<Long> planIds) {
  }

  private final SalesStaffRepository staff;

  public LoadCommissionPlansOperation(SalesStaffRepository staff) {
    this.staff = staff;
  }

  @Override
  public Map<Long, PlanRates> execute(UnitOfWork uow, Input in) {
    return staff.plans(uow, in.companyId(), in.planIds());
  }
}
