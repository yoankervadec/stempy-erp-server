package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether a live site names the location as its default (then it can't be disabled or deleted). */
public class IsDefaultLocationOperation implements Operation<IsDefaultLocationOperation.Input, Boolean> {

  public record Input(long companyId, long locationId) {
  }

  private final InventoryRepository inventory;

  public IsDefaultLocationOperation(InventoryRepository inventory) {
    this.inventory = inventory;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return inventory.isDefaultLocation(uow, in.companyId(), in.locationId());
  }
}
