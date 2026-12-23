package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.ReceiptLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.ReceiptSource;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.StoredPrint;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A transaction as its receipt shows it (docs/ARCHITECTURE.md §33.14): the
 * header with its store, register and customer, the live lines, the prints so
 * far. lock: the transaction FOR UPDATE first, so its prints are numbered one
 * after the other. Empty when there is no such transaction.
 */
public class LoadReceiptOperation implements Operation<LoadReceiptOperation.Input,
    Optional<LoadReceiptOperation.Output>> {

  public record Input(long companyId, long transactionId, boolean lock) {
  }

  /**
   * @param cancelledLines a change of a customer order with lines of its own (§33.15 step 9f2): the order's
   *                       lines it cancelled; else empty (a change without lines prints them as its lines)
   */
  public record Output(ReceiptSource source, List<ReceiptLine> lines, List<StoredPrint> prints,
      List<ReceiptLine> cancelledLines) {
  }

  private final PosReceiptRepository receipts;

  public LoadReceiptOperation(PosReceiptRepository receipts) {
    this.receipts = receipts;
  }

  @Override
  public Optional<Output> execute(UnitOfWork uow, Input in) {
    if (in.lock() && !receipts.lock(uow, in.companyId(), in.transactionId())) {
      return Optional.empty();
    }
    return receipts.source(uow, in.companyId(), in.transactionId())
        .map(s -> {
          List<ReceiptLine> lines = receipts.lines(uow, in.companyId(), in.transactionId());
          boolean own = s.orderChange() && receipts.hasOwnLines(uow, in.companyId(), in.transactionId());
          return new Output(s, lines, receipts.prints(uow, in.companyId(), in.transactionId()),
              own ? receipts.orderLines(uow, in.companyId(), in.transactionId()) : List.of());
        });
  }
}
