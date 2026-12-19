package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingLine;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The draft, locked until the transaction ends, and its lines; empty if it isn't a live draft of the company. */
public class LoadInvoiceForPostingOperation implements Operation<LoadInvoiceForPostingOperation.Input,
    Optional<LoadInvoiceForPostingOperation.Output>> {

  public record Input(long companyId, long invoiceId) {
  }

  public record Output(PostingInvoice invoice, List<PostingLine> lines) {
  }

  private final SalesRepository sales;

  public LoadInvoiceForPostingOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Optional<Output> execute(UnitOfWork uow, Input in) {
    return sales.lockDraft(uow, in.companyId(), in.invoiceId())
        .map(invoice -> new Output(invoice, sales.lines(uow, in.companyId(), invoice.id())));
  }
}
