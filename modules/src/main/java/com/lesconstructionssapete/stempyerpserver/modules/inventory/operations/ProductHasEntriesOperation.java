package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether the product has ever moved: its type can't change any more. */
public class ProductHasEntriesOperation implements Operation<ProductHasEntriesOperation.Input, Boolean> {

  public record Input(long companyId, long productId) {
  }

  private final LedgerRepository ledger;

  public ProductHasEntriesOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return ledger.productHasEntries(uow, in.companyId(), in.productId());
  }
}
