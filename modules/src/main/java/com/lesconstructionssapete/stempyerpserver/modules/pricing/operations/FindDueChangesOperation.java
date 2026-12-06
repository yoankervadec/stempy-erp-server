package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.DueChange;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Approved changes dated on or before a day, with their company's time zone:
 * the caller decides which are due in their company's today.
 */
public class FindDueChangesOperation implements Operation<LocalDate, List<DueChange>> {

  private final PricingRepository prices;

  public FindDueChangesOperation(PricingRepository prices) {
    this.prices = prices;
  }

  @Override
  public List<DueChange> execute(UnitOfWork uow, LocalDate latest) {
    return prices.dueChanges(uow, latest);
  }
}
