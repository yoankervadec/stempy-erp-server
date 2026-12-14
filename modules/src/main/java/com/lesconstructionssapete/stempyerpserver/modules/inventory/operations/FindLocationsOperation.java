package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.LocationInfo;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live locations among these ids, by id; an unknown one is absent. */
public class FindLocationsOperation implements Operation<FindLocationsOperation.Input, Map<Long, LocationInfo>> {

  public record Input(long companyId, Collection<Long> locationIds) {
  }

  private final InventoryRepository inventory;

  public FindLocationsOperation(InventoryRepository inventory) {
    this.inventory = inventory;
  }

  @Override
  public Map<Long, LocationInfo> execute(UnitOfWork uow, Input in) {
    return inventory.locationsById(uow, in.companyId(), in.locationIds());
  }
}
