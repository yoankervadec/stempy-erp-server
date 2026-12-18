package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.PastPriceLine;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A cart's sale lines at a past price (docs/ARCHITECTURE.md §33.10, §33.15 step 5c). */
public class LoadPastPriceLinesOperation implements Operation<LoadPastPriceLinesOperation.Input, List<PastPriceLine>> {

  public record Input(long companyId, long transactionId) {
  }

  private final PosReturnRepository returns;

  public LoadPastPriceLinesOperation(PosReturnRepository returns) {
    this.returns = returns;
  }

  @Override
  public List<PastPriceLine> execute(UnitOfWork uow, Input in) {
    return returns.pastPriceLines(uow, in.companyId(), in.transactionId());
  }
}
