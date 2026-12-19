package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Each customer's balance at the end of a day, those not zero (docs/ARCHITECTURE.md §33.15 step 7b2). */
public class LoadBalancesAtOperation implements Operation<LoadBalancesAtOperation.Input, Map<Long, BigDecimal>> {

  public record Input(long companyId, LocalDate date) {
  }

  private final CustomerLedgerRepository ledger;

  public LoadBalancesAtOperation(CustomerLedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Map<Long, BigDecimal> execute(UnitOfWork uow, Input in) {
    return ledger.balancesAt(uow, in.companyId(), in.date());
  }
}
