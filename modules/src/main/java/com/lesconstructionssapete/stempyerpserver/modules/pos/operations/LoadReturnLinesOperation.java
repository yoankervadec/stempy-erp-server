package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.ReturnLine;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A cart's RETURN and PRICE_ADJUSTMENT lines, in line order (docs/ARCHITECTURE.md §33.10). */
public class LoadReturnLinesOperation implements Operation<LoadReturnLinesOperation.Input, List<ReturnLine>> {

  public record Input(long companyId, long transactionId) {
  }

  private final PosReturnRepository returns;

  public LoadReturnLinesOperation(PosReturnRepository returns) {
    this.returns = returns;
  }

  @Override
  public List<ReturnLine> execute(UnitOfWork uow, Input in) {
    return returns.returnLines(uow, in.companyId(), in.transactionId());
  }
}
