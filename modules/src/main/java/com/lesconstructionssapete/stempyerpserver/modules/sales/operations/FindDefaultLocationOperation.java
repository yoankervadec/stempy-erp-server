package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Where a new invoice's stock leaves from: the sales setup's default location, if any. Input: the company id. */
public class FindDefaultLocationOperation implements Operation<Long, Optional<Long>> {

  private final SalesRepository sales;

  public FindDefaultLocationOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Long companyId) {
    return sales.defaultLocation(uow, companyId);
  }
}
