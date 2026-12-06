package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Whether something live still points at a site (one of its locations, a
 * product's replenishment at it or from it): then it can't be deleted.
 */
public class SiteInUseOperation implements Operation<SiteInUseOperation.Input, Boolean> {

  public record Input(long companyId, long siteId) {
  }

  private final InventoryRepository inventory;

  public SiteInUseOperation(InventoryRepository inventory) {
    this.inventory = inventory;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return inventory.siteInUse(uow, in.companyId(), in.siteId());
  }
}
