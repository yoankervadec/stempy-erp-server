package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.Balance;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What is open on a customer's ledger (docs/ARCHITECTURE.md §33.15 step 7),
 * overdue as of a date; {@code current}: the latest committed entries, read
 * under a lock (a credit check), not the transaction's snapshot.
 */
public class LoadCustomerBalanceOperation implements Operation<LoadCustomerBalanceOperation.Input, Balance> {

  public record Input(long companyId, long customerId, LocalDate asOf, boolean current) {
  }

  private final CustomerLedgerRepository ledger;

  public LoadCustomerBalanceOperation(CustomerLedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Balance execute(UnitOfWork uow, Input in) {
    return ledger.balance(uow, in.companyId(), in.customerId(), in.asOf(), in.current());
  }
}
