package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository.EntryCost;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** An entry of the company a return applies to, and what it cost. */
public class FindEntryCostOperation implements Operation<FindEntryCostOperation.Input, Optional<EntryCost>> {

  public record Input(long companyId, long entryId) {
  }

  private final LedgerRepository ledger;

  public FindEntryCostOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Optional<EntryCost> execute(UnitOfWork uow, Input in) {
    return ledger.entryCost(uow, in.companyId(), in.entryId());
  }
}
