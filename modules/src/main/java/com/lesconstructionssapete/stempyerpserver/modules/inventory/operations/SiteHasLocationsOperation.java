package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether a site still has a live location (then it can't be deleted). */
public class SiteHasLocationsOperation implements Operation<SiteHasLocationsOperation.Input, Boolean> {

  public record Input(long companyId, long siteId) {
  }

  private final InventoryRepository inventory;

  public SiteHasLocationsOperation(InventoryRepository inventory) {
    this.inventory = inventory;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return inventory.siteHasLocations(uow, in.companyId(), in.siteId());
  }
}
