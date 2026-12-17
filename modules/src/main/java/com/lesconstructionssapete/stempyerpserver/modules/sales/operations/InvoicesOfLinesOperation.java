package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The posted invoices (or credit notes) of posted lines of the company: line id -> its document's id. */
public class InvoicesOfLinesOperation implements Operation<InvoicesOfLinesOperation.Input, Map<Long, Long>> {

  public record Input(long companyId, Collection<Long> lineIds) {
  }

  private final SalesRepository sales;

  public InvoicesOfLinesOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Map<Long, Long> execute(UnitOfWork uow, Input in) {
    return sales.invoicesOfLines(uow, in.companyId(), in.lineIds());
  }
}
