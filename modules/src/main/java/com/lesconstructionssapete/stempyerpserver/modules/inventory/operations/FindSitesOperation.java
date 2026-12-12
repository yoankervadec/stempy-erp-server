package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteInfo;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live sites among these ids, by id; an unknown one is absent. */
public class FindSitesOperation implements Operation<FindSitesOperation.Input, Map<Long, SiteInfo>> {

  public record Input(long companyId, Collection<Long> siteIds) {
  }

  private final InventoryRepository inventory;

  public FindSitesOperation(InventoryRepository inventory) {
    this.inventory = inventory;
  }

  @Override
  public Map<Long, SiteInfo> execute(UnitOfWork uow, Input in) {
    return inventory.sitesById(uow, in.companyId(), in.siteIds());
  }
}
