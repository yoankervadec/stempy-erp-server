package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Collection;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Marks the value entries of these ledger entries as carried by a GL entry. */
public class LinkJournalEntryOperation implements Operation<LinkJournalEntryOperation.Input, Void> {

  public record Input(long companyId, Collection<Long> entryIds, long journalEntryId) {
  }

  private final LedgerRepository ledger;

  public LinkJournalEntryOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    ledger.linkJournalEntry(uow, in.companyId(), in.entryIds(), in.journalEntryId());
    return null;
  }
}
