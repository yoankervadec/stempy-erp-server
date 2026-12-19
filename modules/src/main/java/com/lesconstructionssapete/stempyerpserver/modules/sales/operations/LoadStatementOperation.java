package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.StatementLines;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A customer's activity for a period (docs/ARCHITECTURE.md §33.15 step 7b2):
 * what they owed before it, and their entries dated in it.
 */
public class LoadStatementOperation implements Operation<LoadStatementOperation.Input, LoadStatementOperation.Activity> {

  public record Input(long companyId, long customerId, LocalDate from, LocalDate to) {
  }

  public record Activity(BigDecimal opening, List<StatementLines.Entry> entries) {
  }

  private final CustomerLedgerRepository ledger;

  public LoadStatementOperation(CustomerLedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Activity execute(UnitOfWork uow, Input in) {
    return new Activity(ledger.balanceBefore(uow, in.companyId(), in.customerId(), in.from()),
        ledger.entriesBetween(uow, in.companyId(), in.customerId(), in.from(), in.to()));
  }
}
