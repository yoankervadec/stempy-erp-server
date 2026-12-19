package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PriceSource;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PriceType;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.NewPrice;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A new product's first price (§32.2): REGULAR, INITIAL, from the day it was
 * created in its company's time zone.
 */
public class WriteInitialPriceOperation implements Operation<WriteInitialPriceOperation.Input, Void> {

  public record Input(long companyId, long productId, BigDecimal unitPrice, long priceUnitId, Instant createdAt,
      long userId) {
  }

  private final PricingRepository prices;

  public WriteInitialPriceOperation(PricingRepository prices) {
    this.prices = prices;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    ZoneId zone = prices.companyTimeZone(uow, in.companyId()).map(WriteInitialPriceOperation::zone)
        .orElse(ZoneOffset.UTC);
    prices.insertPrice(uow, new NewPrice(in.companyId(), in.productId(), PriceType.REGULAR, in.unitPrice(),
        in.priceUnitId(), LocalDate.ofInstant(in.createdAt(), zone), PriceSource.INITIAL, null, in.createdAt(), in.userId()));
    return null;
  }

  private static ZoneId zone(String id) {
    try {
      return ZoneId.of(id);
    } catch (DateTimeException e) {
      return ZoneOffset.UTC;
    }
  }
}
