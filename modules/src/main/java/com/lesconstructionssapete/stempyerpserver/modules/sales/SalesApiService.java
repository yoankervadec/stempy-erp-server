package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.time.Clock;

import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordLedgerEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordRegisterEntryOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * SalesApi: the sales register's writes (docs/ARCHITECTURE.md §28.12), a sale
 * created and posted in one call (SalesPostingService), and payments in the
 * customer ledger (§33.6), for the POS.
 */
public class SalesApiService implements SalesApi {

  private final RecordRegisterEntryOperation recordEntry;
  private final SalesPostingService posting;
  private final RecordLedgerEntryOperation recordLedgerEntry;
  private final Clock clock;

  public SalesApiService(RecordRegisterEntryOperation recordEntry, SalesPostingService posting,
      RecordLedgerEntryOperation recordLedgerEntry, Clock clock) {
    this.recordEntry = recordEntry;
    this.posting = posting;
    this.recordLedgerEntry = recordLedgerEntry;
    this.clock = clock;
  }

  @Override
  public long register(UnitOfWork uow, RequestContext rc, RegisterEntry entry) {
    return recordEntry.execute(uow, new RecordRegisterEntryOperation.Input(rc.companyId(), entry, clock.instant(),
        rc.userId()));
  }

  @Override
  public PostedSale postSale(UnitOfWork uow, RequestContext rc, Sale sale) {
    return posting.postSale(uow, rc, sale);
  }

  @Override
  public long recordPayment(UnitOfWork uow, RequestContext rc, LedgerPayment payment) {
    if (payment.amount().signum() <= 0) {
      throw new IllegalArgumentException("A payment's amount is above zero: " + payment.amount());
    }
    return recordLedgerEntry.execute(uow, new CustomerLedgerRepository.NewEntry(rc.companyId(),
        payment.customerId(), payment.date(), LedgerEntryType.PAYMENT, payment.amount().negate(), null,
        payment.sourceType(), payment.sourceId(), payment.sourceNo(), null, payment.appliedToEntryId(),
        clock.instant(), rc.userId()));
  }
}
