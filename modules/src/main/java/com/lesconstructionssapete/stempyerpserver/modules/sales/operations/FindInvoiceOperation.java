package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingInvoice;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A posted invoice of the company (§28.12); with {@code lock}, locked until
 * the transaction ends (posting a credit note locks the invoice it credits, so
 * two credit notes of one invoice post one after the other).
 */
public class FindInvoiceOperation implements Operation<FindInvoiceOperation.Input, Optional<PostingInvoice>> {

  public record Input(long companyId, long invoiceId, boolean lock) {
  }

  private final SalesRepository sales;

  public FindInvoiceOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Optional<PostingInvoice> execute(UnitOfWork uow, Input in) {
    return in.lock() ? sales.lockPosted(uow, in.companyId(), in.invoiceId())
        : sales.findPosted(uow, in.companyId(), in.invoiceId());
  }
}
