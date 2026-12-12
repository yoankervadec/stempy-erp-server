package com.lesconstructionssapete.stempyerpserver.modules.staff.operations;

import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.PlanRates;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live commission plans with these ids and their rates, by id (§33.11). */
public class LoadCommissionPlansOperation implements Operation<LoadCommissionPlansOperation.Input,
    Map<Long, PlanRates>> {

  public record Input(long companyId, Collection<Long> planIds) {
  }

  private final StaffRepository staff;

  public LoadCommissionPlansOperation(StaffRepository staff) {
    this.staff = staff;
  }

  @Override
  public Map<Long, PlanRates> execute(UnitOfWork uow, Input in) {
    return staff.plans(uow, in.companyId(), in.planIds());
  }
}
