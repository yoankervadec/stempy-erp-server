package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.CreditDraftLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingInvoice;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Writes the draft of a credit note posted in the same transaction
 * (SalesApi.postCredit, docs/ARCHITECTURE.md §28.7, §28.12); returns its id.
 * Not audited: posting moves it at once and audits POSTED.
 */
public class InsertCreditDraftOperation implements Operation<InsertCreditDraftOperation.Input, Long> {

  public record Input(long companyId, PostingInvoice invoice, LocalDate date, Long locationId,
      String customerReference, List<CreditDraftLine> lines, Instant at, long userId) {
  }

  private final SalesRepository sales;

  public InsertCreditDraftOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    return sales.insertCreditDraft(uow, in.companyId(), in.invoice(), in.date(), in.locationId(),
        in.customerReference(), in.lines(), in.at(), in.userId());
  }
}
