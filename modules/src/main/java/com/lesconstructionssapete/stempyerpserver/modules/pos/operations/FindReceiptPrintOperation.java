package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.StoredPrint;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A print by its id: what a retried print answers again. */
public class FindReceiptPrintOperation implements Operation<FindReceiptPrintOperation.Input,
    Optional<StoredPrint>> {

  public record Input(long companyId, long printId) {
  }

  private final PosReceiptRepository receipts;

  public FindReceiptPrintOperation(PosReceiptRepository receipts) {
    this.receipts = receipts;
  }

  @Override
  public Optional<StoredPrint> execute(UnitOfWork uow, Input in) {
    return receipts.print(uow, in.companyId(), in.printId());
  }
}
