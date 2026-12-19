package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository.JournalLineRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository.JournalRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live inventory journal of the company, locked until the transaction ends, and its lines in order. */
public class LockJournalOperation implements Operation<LockJournalOperation.Input, Optional<LockJournalOperation.Loaded>> {

  public record Input(long companyId, long journalId) {
  }

  public record Loaded(JournalRow journal, List<JournalLineRow> lines) {
  }

  private final InventoryJournalRepository journals;

  public LockJournalOperation(InventoryJournalRepository journals) {
    this.journals = journals;
  }

  @Override
  public Optional<Loaded> execute(UnitOfWork uow, Input in) {
    return journals.lockJournal(uow, in.companyId(), in.journalId())
        .map(j -> new Loaded(j, journals.lines(uow, in.companyId(), j.id())));
  }
}
