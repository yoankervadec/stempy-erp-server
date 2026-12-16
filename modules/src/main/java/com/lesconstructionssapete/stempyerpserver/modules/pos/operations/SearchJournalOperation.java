package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.JournalQuery;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.JournalRow;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.JournalTender;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A page of a store's electronic journal (docs/ARCHITECTURE.md §33.14): its
 * completed and voided transactions, newest first, with their approved
 * payments. The rows hold one more than the limit when there is a next page.
 */
public class SearchJournalOperation implements Operation<JournalQuery, SearchJournalOperation.Output> {

  public record Output(List<JournalRow> rows, List<JournalTender> tenders) {
  }

  private final PosReceiptRepository receipts;

  public SearchJournalOperation(PosReceiptRepository receipts) {
    this.receipts = receipts;
  }

  @Override
  public Output execute(UnitOfWork uow, JournalQuery q) {
    List<JournalRow> rows = receipts.journal(uow, q);
    return new Output(rows, receipts.tenders(uow, q.companyId(), rows.stream().map(JournalRow::id).toList()));
  }
}
