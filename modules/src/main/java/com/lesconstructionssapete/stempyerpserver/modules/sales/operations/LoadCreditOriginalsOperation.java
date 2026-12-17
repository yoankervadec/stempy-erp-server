package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CreditPricing;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The lines of a posted invoice as its credit notes price them (CreditPricing,
 * docs/ARCHITECTURE.md §28.7): each line's units and amount, its tax snapshot,
 * and what posted credit notes already took of them; by line id.
 */
public class LoadCreditOriginalsOperation implements Operation<LoadCreditOriginalsOperation.Input,
    Map<Long, CreditPricing.Original>> {

  public record Input(long companyId, long invoiceId) {
  }

  private final SalesRepository sales;

  public LoadCreditOriginalsOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Map<Long, CreditPricing.Original> execute(UnitOfWork uow, Input in) {
    return sales.creditOriginals(uow, in.companyId(), in.invoiceId());
  }
}
