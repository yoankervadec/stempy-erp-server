package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The id of the company's live inventory setup; empty if it has none. Input: the company id. */
public class FindSetupIdOperation implements Operation<Long, Optional<Long>> {

  private final InventoryJournalRepository journals;

  public FindSetupIdOperation(InventoryJournalRepository journals) {
    this.journals = journals;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Long companyId) {
    return journals.findSetupId(uow, companyId);
  }
}
