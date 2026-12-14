package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.CreditedLine;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The lines of the invoice a credit note credits, by id, with what posted
 * credit notes already brought back to stock from each (§30.8).
 */
public class LoadCreditedLinesOperation implements Operation<LoadCreditedLinesOperation.Input,
    Map<Long, CreditedLine>> {

  public record Input(long companyId, long invoiceId) {
  }

  private final SalesRepository sales;

  public LoadCreditedLinesOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Map<Long, CreditedLine> execute(UnitOfWork uow, Input in) {
    return sales.creditedLines(uow, in.companyId(), in.invoiceId());
  }
}
