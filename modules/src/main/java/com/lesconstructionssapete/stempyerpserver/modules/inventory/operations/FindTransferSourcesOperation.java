package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** For one product: the site each of its sites is transferred from (its live TRANSFER rows), by site. */
public class FindTransferSourcesOperation implements Operation<FindTransferSourcesOperation.Input, Map<Long, Long>> {

  public record Input(long companyId, long productId) {
  }

  private final InventoryRepository inventory;

  public FindTransferSourcesOperation(InventoryRepository inventory) {
    this.inventory = inventory;
  }

  @Override
  public Map<Long, Long> execute(UnitOfWork uow, Input in) {
    return inventory.transferSources(uow, in.companyId(), in.productId());
  }
}
