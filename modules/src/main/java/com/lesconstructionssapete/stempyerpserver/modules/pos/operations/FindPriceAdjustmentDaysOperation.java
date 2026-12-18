package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A store's price adjustment window in days (docs/ARCHITECTURE.md §33.2, §33.10). */
public class FindPriceAdjustmentDaysOperation
    implements Operation<FindPriceAdjustmentDaysOperation.Input, Optional<Integer>> {

  public record Input(long companyId, long storeId) {
  }

  private final PosReturnRepository returns;

  public FindPriceAdjustmentDaysOperation(PosReturnRepository returns) {
    this.returns = returns;
  }

  @Override
  public Optional<Integer> execute(UnitOfWork uow, Input in) {
    return returns.priceAdjustmentDays(uow, in.companyId(), in.storeId());
  }
}
