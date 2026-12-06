package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.PendingPrice;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The new prices of approved, not yet applied, changes for some products,
 * effective on or before a date, oldest first (§32.4): what a draft's
 * current price must count "as things stand".
 */
public class FindPendingPricesOperation implements Operation<FindPendingPricesOperation.Input, List<PendingPrice>> {

  /** @param exceptChangeId the change being looked at, left out; null for none */
  public record Input(long companyId, Collection<Long> productIds, LocalDate date, Long exceptChangeId) {
    public Input {
      productIds = List.copyOf(productIds);
    }
  }

  private final PricingRepository prices;

  public FindPendingPricesOperation(PricingRepository prices) {
    this.prices = prices;
  }

  @Override
  public List<PendingPrice> execute(UnitOfWork uow, Input in) {
    return prices.pendingPrices(uow, in.companyId(), in.productIds(), in.date(), in.exceptChangeId());
  }
}
