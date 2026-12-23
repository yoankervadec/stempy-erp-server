package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Collection;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.EntryApplication.Open;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The open entries a locked balance names, oldest first, locked by primary
 * key (§30.4).
 */
public class LoadOpenEntriesOperation implements Operation<LoadOpenEntriesOperation.Input, List<Open>> {

  public record Input(Collection<Long> entryIds) {
  }

  private final LedgerRepository ledger;

  public LoadOpenEntriesOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public List<Open> execute(UnitOfWork uow, Input in) {
    return ledger.openEntries(uow, in.entryIds());
  }
}
