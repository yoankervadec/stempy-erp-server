package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerEntryType;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterSourceType;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The customer ledger entry a document wrote (a posted invoice's INVOICE entry), if any. */
public class FindLedgerEntryOperation implements Operation<FindLedgerEntryOperation.Input, Optional<Long>> {

  public record Input(long companyId, RegisterSourceType sourceType, long sourceId, LedgerEntryType type) {
  }

  private final CustomerLedgerRepository ledger;

  public FindLedgerEntryOperation(CustomerLedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Input in) {
    return ledger.findBySource(uow, in.companyId(), in.sourceType(), in.sourceId(), in.type());
  }
}
