package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether the product already has a live row at the site (at most one). */
public class ProductSiteExistsOperation implements Operation<ProductSiteExistsOperation.Input, Boolean> {

  public record Input(long companyId, long productId, long siteId) {
  }

  private final InventoryRepository inventory;

  public ProductSiteExistsOperation(InventoryRepository inventory) {
    this.inventory = inventory;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return inventory.productSiteExists(uow, in.companyId(), in.productId(), in.siteId());
  }
}
