package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether inventory points at the product (an entry, a live product site): it can't be deleted. */
public class ProductInUseOperation implements Operation<ProductInUseOperation.Input, Boolean> {

  public record Input(long companyId, long productId) {
  }

  private final LedgerRepository ledger;

  public ProductInUseOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return ledger.productInUse(uow, in.companyId(), in.productId());
  }
}
