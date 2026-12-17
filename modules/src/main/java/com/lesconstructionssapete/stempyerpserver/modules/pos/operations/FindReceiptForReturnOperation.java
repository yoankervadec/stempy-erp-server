package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.ReceiptLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.ReceiptRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A completed transaction of the company and its sale lines, as a return
 * shows it (docs/ARCHITECTURE.md §33.10).
 */
public class FindReceiptForReturnOperation implements Operation<FindReceiptForReturnOperation.Input,
    Optional<FindReceiptForReturnOperation.Output>> {

  public record Input(long companyId, long transactionId) {
  }

  public record Output(ReceiptRow receipt, List<ReceiptLine> lines) {
  }

  private final PosReturnRepository returns;

  public FindReceiptForReturnOperation(PosReturnRepository returns) {
    this.returns = returns;
  }

  @Override
  public Optional<Output> execute(UnitOfWork uow, Input in) {
    return returns.receipt(uow, in.companyId(), in.transactionId()).map(r -> new Output(r, returns.saleLines(uow, in.companyId(), r.id())));
  }
}
