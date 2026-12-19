package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingLine;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A posted invoice, locked until the transaction ends, and its lines; empty if the company has none of this id. */
public class LoadPostedInvoiceOperation implements Operation<LoadPostedInvoiceOperation.Input,
    Optional<LoadPostedInvoiceOperation.Output>> {

  public record Input(long companyId, long invoiceId) {
  }

  public record Output(PostingInvoice invoice, List<PostingLine> lines) {
  }

  private final SalesRepository sales;

  public LoadPostedInvoiceOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Optional<Output> execute(UnitOfWork uow, Input in) {
    return sales.lockPosted(uow, in.companyId(), in.invoiceId())
        .map(invoice -> new Output(invoice, sales.postedLines(uow, in.companyId(), invoice.id())));
  }
}
