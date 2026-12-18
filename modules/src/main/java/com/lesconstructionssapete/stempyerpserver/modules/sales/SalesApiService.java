package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.time.Clock;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordLedgerEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordRegisterEntryOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * SalesApi: the sales register's writes (docs/ARCHITECTURE.md §28.12), a sale
 * or a credit note created and posted in one call (SalesPostingService),
 * returns priced (§28.7), and payments and refunds in the customer ledger
 * (§33.6), for the POS.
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
  public PostedSale postReturn(UnitOfWork uow, RequestContext rc, Sale sale) {
    return posting.postReturn(uow, rc, sale);
  }

  @Override
  public PostedSale postCredit(UnitOfWork uow, RequestContext rc, Credit credit) {
    return posting.postCredit(uow, rc, credit);
  }

  @Override
  public List<ReturnQuote> quoteReturns(UnitOfWork uow, long companyId, List<ReturnAsk> asks) {
    return asks.isEmpty() ? List.of() : posting.quoteReturns(uow, companyId, asks);
  }

  @Override
  public long recordRefund(UnitOfWork uow, RequestContext rc, LedgerPayment refund) {
    if (refund.amount().signum() <= 0) {
      throw new IllegalArgumentException("A refund's amount is above zero: " + refund.amount());
    }
    return recordLedgerEntry.execute(uow, new CustomerLedgerRepository.NewEntry(rc.companyId(),
        refund.customerId(), refund.date(), LedgerEntryType.REFUND, refund.amount(), null, refund.sourceType(),
        refund.sourceId(), refund.sourceNo(), null, refund.appliedToEntryId(), clock.instant(), rc.userId()));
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
