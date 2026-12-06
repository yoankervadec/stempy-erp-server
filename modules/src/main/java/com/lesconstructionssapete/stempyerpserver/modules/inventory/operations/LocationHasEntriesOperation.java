package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether stock ever moved at the location: it can't be deleted. */
public class LocationHasEntriesOperation implements Operation<LocationHasEntriesOperation.Input, Boolean> {

  public record Input(long companyId, long locationId) {
  }

  private final LedgerRepository ledger;

  public LocationHasEntriesOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return ledger.locationHasEntries(uow, in.companyId(), in.locationId());
  }
}
