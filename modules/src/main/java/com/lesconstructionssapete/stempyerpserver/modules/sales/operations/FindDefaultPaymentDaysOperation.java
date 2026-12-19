package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A customer's payment terms when they have none (§33.15 step 7): the sales
 * setup's net days, if any. Input: the company id.
 */
public class FindDefaultPaymentDaysOperation implements Operation<Long, Optional<Long>> {

  private final SalesRepository sales;

  public FindDefaultPaymentDaysOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Long companyId) {
    return sales.defaultPaymentDays(uow, companyId);
  }
}
