package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SellableLocation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A site's enabled, sellable locations, by code. */
public class ListSellableLocationsOperation implements Operation<ListSellableLocationsOperation.Input, List<SellableLocation>> {

  public record Input(long companyId, long siteId) {
  }

  private final InventoryRepository repository;

  public ListSellableLocationsOperation(InventoryRepository repository) {
    this.repository = repository;
  }

  @Override
  public List<SellableLocation> execute(UnitOfWork uow, Input in) {
    return repository.sellableLocations(uow, in.companyId(), in.siteId());
  }
}
