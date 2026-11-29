package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingSetup;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live sales setup with its revenue accounts by category. Input: the company id. */
public class LoadPostingSetupOperation implements Operation<Long, Optional<PostingSetup>> {

  private final SalesRepository sales;

  public LoadPostingSetupOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Optional<PostingSetup> execute(UnitOfWork uow, Long companyId) {
    return sales.setup(uow, companyId);
  }
}
