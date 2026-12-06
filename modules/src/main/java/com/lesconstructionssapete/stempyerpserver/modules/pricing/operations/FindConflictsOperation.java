package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.Conflict;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Other approved changes of the same date that change one of the same products (§32.4). */
public class FindConflictsOperation implements Operation<FindConflictsOperation.Input, List<Conflict>> {

  public record Input(long companyId, long changeId, LocalDate effectiveDate, Collection<Long> productIds) {
    public Input {
      productIds = List.copyOf(productIds);
    }
  }

  private final PricingRepository prices;

  public FindConflictsOperation(PricingRepository prices) {
    this.prices = prices;
  }

  @Override
  public List<Conflict> execute(UnitOfWork uow, Input in) {
    return prices.conflicts(uow, in.companyId(), in.changeId(), in.effectiveDate(), in.productIds());
  }
}
