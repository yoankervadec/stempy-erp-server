package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PriceLookup;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.PriceRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The lowest regular price row in force on any day of a range for each
 * product that has one, by product id (§32.2, §33.10).
 */
public class FindLowestPricesOperation implements Operation<FindLowestPricesOperation.Input, Map<Long, PriceRow>> {

  public record Input(long companyId, Collection<Long> productIds, LocalDate from, LocalDate to) {
    public Input {
      productIds = List.copyOf(productIds);
    }
  }

  private final PricingRepository prices;

  public FindLowestPricesOperation(PricingRepository prices) {
    this.prices = prices;
  }

  @Override
  public Map<Long, PriceRow> execute(UnitOfWork uow, Input in) {
    Map<Long, List<PriceRow>> byProduct = new LinkedHashMap<>();
    prices.regularPrices(uow, in.companyId(), in.productIds())
        .forEach(r -> byProduct.computeIfAbsent(r.productId(), k -> new ArrayList<>()).add(r));
    Map<Long, PriceRow> out = new LinkedHashMap<>();
    byProduct.forEach((productId, rows) -> PriceLookup.lowest(rows, in.from(), in.to())
        .ifPresent(r -> out.put(productId, r)));
    return out;
  }
}
