package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository.PostingSetup;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The accounts of the company's live inventory setup, with its category overrides. Input: the company id. */
public class LoadPostingSetupOperation implements Operation<Long, Optional<PostingSetup>> {

  private final InventoryJournalRepository journals;

  public LoadPostingSetupOperation(InventoryJournalRepository journals) {
    this.journals = journals;
  }

  @Override
  public Optional<PostingSetup> execute(UnitOfWork uow, Long companyId) {
    return journals.setup(uow, companyId);
  }
}
