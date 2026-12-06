package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository.LocationRef;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live location of the company: its site, and whether it is enabled. */
public class FindLocationOperation implements Operation<FindLocationOperation.Input, Optional<LocationRef>> {

  public record Input(long companyId, long locationId) {
  }

  private final InventoryRepository inventory;

  public FindLocationOperation(InventoryRepository inventory) {
    this.inventory = inventory;
  }

  @Override
  public Optional<LocationRef> execute(UnitOfWork uow, Input in) {
    return inventory.location(uow, in.companyId(), in.locationId());
  }
}
