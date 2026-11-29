package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The id of the company's live sales setup; empty if it has none. Input: the company id. */
public class FindSetupIdOperation implements Operation<Long, Optional<Long>> {

  private final SalesRepository sales;

  public FindSetupIdOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Long companyId) {
    return sales.findSetupId(uow, companyId);
  }
}
