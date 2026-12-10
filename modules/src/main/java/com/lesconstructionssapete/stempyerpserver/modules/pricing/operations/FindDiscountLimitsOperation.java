package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.util.Collection;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Limits;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The discount limits of these roles of the company, one per role that has a row. */
public class FindDiscountLimitsOperation implements Operation<FindDiscountLimitsOperation.Input, List<Limits>> {

  public record Input(long companyId, Collection<Long> roleIds) {
  }

  private final PricingRepository repository;

  public FindDiscountLimitsOperation(PricingRepository repository) {
    this.repository = repository;
  }

  @Override
  public List<Limits> execute(UnitOfWork uow, Input in) {
    return repository.discountLimits(uow, in.companyId(), in.roleIds());
  }
}
