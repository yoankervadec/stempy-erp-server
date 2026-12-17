package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.ReceiptRow;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.ReceiptSearch;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's completed transactions a return looks for, newest first (docs/ARCHITECTURE.md §33.10). */
public class SearchReceiptsOperation implements Operation<SearchReceiptsOperation.Input, List<ReceiptRow>> {

  public record Input(long companyId, ReceiptSearch search) {
  }

  private final PosReturnRepository returns;

  public SearchReceiptsOperation(PosReturnRepository returns) {
    this.returns = returns;
  }

  @Override
  public List<ReceiptRow> execute(UnitOfWork uow, Input in) {
    return returns.receipts(uow, in.companyId(), in.search());
  }
}
