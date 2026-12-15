package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.CartLine;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A cart's live lines, by line number: what a scan merges into (docs/ARCHITECTURE.md §33.4). */
public class LoadCartLinesOperation implements Operation<LoadCartLinesOperation.Input, List<CartLine>> {

  public record Input(long companyId, long transactionId) {
  }

  private final PosCartRepository carts;

  public LoadCartLinesOperation(PosCartRepository carts) {
    this.carts = carts;
  }

  @Override
  public List<CartLine> execute(UnitOfWork uow, Input in) {
    return carts.lines(uow, in.companyId(), in.transactionId());
  }
}
