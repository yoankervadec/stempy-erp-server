package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.ChangeLineRow;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.ChangeRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live price change of the company, locked until the transaction ends, and its lines in order. */
public class LockPriceChangeOperation
    implements Operation<LockPriceChangeOperation.Input, Optional<LockPriceChangeOperation.Loaded>> {

  public record Input(long companyId, long changeId) {
  }

  public record Loaded(ChangeRow change, List<ChangeLineRow> lines) {
  }

  private final PricingRepository prices;

  public LockPriceChangeOperation(PricingRepository prices) {
    this.prices = prices;
  }

  @Override
  public Optional<Loaded> execute(UnitOfWork uow, Input in) {
    return prices.lockChange(uow, in.companyId(), in.changeId())
        .map(c -> new Loaded(c, prices.changeLines(uow, in.companyId(), c.id())));
  }
}
