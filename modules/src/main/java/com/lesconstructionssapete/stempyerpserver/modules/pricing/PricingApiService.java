package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.time.LocalDate;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindRegularPricesOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Implements PricingApi (orchestrator): runs in the caller's transaction. */
public class PricingApiService implements PricingApi {

  private final FindRegularPricesOperation findRegular;

  PricingApiService(FindRegularPricesOperation findRegular) {
    this.findRegular = findRegular;
  }

  @Override
  public Map<Long, Price> prices(UnitOfWork uow, long companyId, Collection<Long> productIds, LocalDate date) {
    Map<Long, Price> out = new LinkedHashMap<>();
    if (productIds.isEmpty()) {
      return out;
    }
    findRegular.execute(uow, new FindRegularPricesOperation.Input(companyId, productIds, date))
        .forEach((productId, r) -> out.put(productId, new Price(productId, r.unitPrice(), r.startsOn(),
            r.sourceType(), r.sourceId(), r.unitPrice())));
    return out;
  }
}
