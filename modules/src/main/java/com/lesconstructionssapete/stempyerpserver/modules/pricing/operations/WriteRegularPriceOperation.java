package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PriceSource;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PriceType;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.NewPrice;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A new regular price from a date on (§32.2): the price in force that day is
 * closed, then the new row written. The caller holds the change's lock.
 */
public class WriteRegularPriceOperation implements Operation<WriteRegularPriceOperation.Input, Void> {

  public record Input(long companyId, long productId, BigDecimal unitPrice, long priceUnitId, LocalDate startsOn,
      long changeId, Instant at, long userId) {
  }

  private final PricingRepository prices;

  public WriteRegularPriceOperation(PricingRepository prices) {
    this.prices = prices;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    prices.closeRegularPrices(uow, in.companyId(), in.productId(), in.startsOn());
    prices.insertPrice(uow, new NewPrice(in.companyId(), in.productId(), PriceType.REGULAR, in.unitPrice(),
        in.priceUnitId(), in.startsOn(), PriceSource.PRICE_CHANGE, in.changeId(), in.at(), in.userId()));
    return null;
  }
}
