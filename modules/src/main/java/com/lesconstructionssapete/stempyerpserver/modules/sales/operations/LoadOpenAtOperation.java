package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.OpenAt;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The ledger entries open at the end of a day, rebuilt from the entries and
 * the applications in force then (docs/ARCHITECTURE.md §33.15 step 7b2), for
 * one customer or ({@code customerId} null) all.
 */
public class LoadOpenAtOperation implements Operation<LoadOpenAtOperation.Input, List<OpenAt>> {

  /** @param undoneBefore the start of the day after {@code asOf}, UTC as unapplied_at is stored */
  public record Input(long companyId, Long customerId, LocalDate asOf, LocalDateTime undoneBefore) {
  }

  private final CustomerLedgerRepository ledger;

  public LoadOpenAtOperation(CustomerLedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public List<OpenAt> execute(UnitOfWork uow, Input in) {
    return ledger.openAt(uow, in.companyId(), in.customerId(), in.asOf(), in.undoneBefore());
  }
}
