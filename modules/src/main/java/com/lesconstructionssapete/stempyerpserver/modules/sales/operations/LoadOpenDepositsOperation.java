package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.LedgerRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What a customer order's deposits still have open to apply (§33.15 step
 * 9e), above zero or zero; read without locks.
 */
public class LoadOpenDepositsOperation implements Operation<LoadOpenDepositsOperation.Input, BigDecimal> {

  public record Input(long companyId, long customerOrderId) {
  }

  private final CustomerLedgerRepository ledger;

  public LoadOpenDepositsOperation(CustomerLedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public BigDecimal execute(UnitOfWork uow, Input in) {
    return ledger.openDeposits(uow, in.companyId(), in.customerOrderId(), false).stream()
        .map(LedgerRow::openAmount).filter(a -> a.signum() < 0).map(BigDecimal::negate)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
  }
}
