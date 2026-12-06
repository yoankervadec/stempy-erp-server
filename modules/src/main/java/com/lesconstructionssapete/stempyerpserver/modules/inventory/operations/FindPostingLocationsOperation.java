package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository.LocationRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The live locations of the company a posting names: enabled or not, and their negative stock policy. */
public class FindPostingLocationsOperation
    implements Operation<FindPostingLocationsOperation.Input, Map<Long, LocationRow>> {

  public record Input(long companyId, Collection<Long> locationIds) {
  }

  private final LedgerRepository ledger;

  public FindPostingLocationsOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Map<Long, LocationRow> execute(UnitOfWork uow, Input in) {
    return ledger.locations(uow, in.companyId(), in.locationIds());
  }
}
