package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingSetup;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ApplyDepositsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ApplyLedgerEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadPostingSetupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordLedgerEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordRegisterEntryOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * SalesApi: the sales register's writes (docs/ARCHITECTURE.md §28.12), a sale
 * or a credit note created and posted in one call (SalesPostingService),
 * returns priced (§28.7), and payments and refunds in the customer ledger
 * (§33.6), and the credit check of a sale on account (§33.15 step 7), for
 * the POS.
 */
public class SalesApiService implements SalesApi {

  private final SalesOrderService orders;
  private final ApplyDepositsOperation applyDeposits;
  private final RecordRegisterEntryOperation recordEntry;
  private final SalesPostingService posting;
  private final RecordLedgerEntryOperation recordLedgerEntry;
  private final CustomerCreditService credit;
  private final LoadPostingSetupOperation loadSetup;
  private final ApplyLedgerEntryOperation applyEntry;
  private final Clock clock;

  public SalesApiService(RecordRegisterEntryOperation recordEntry, SalesPostingService posting,
      RecordLedgerEntryOperation recordLedgerEntry, CustomerCreditService credit,
      LoadPostingSetupOperation loadSetup, ApplyLedgerEntryOperation applyEntry, Clock clock,
      SalesOrderService orders, ApplyDepositsOperation applyDeposits) {
    this.orders = orders;
    this.applyDeposits = applyDeposits;
    this.recordEntry = recordEntry;
    this.posting = posting;
    this.recordLedgerEntry = recordLedgerEntry;
    this.credit = credit;
    this.loadSetup = loadSetup;
    this.applyEntry = applyEntry;
    this.clock = clock;
  }

  @Override
  public Optional<OrderLinesQuote> quoteOrderLines(UnitOfWork uow, long companyId, long salesOrderId,
      List<Long> lineIds, LocalDate date) {
    return orders.quote(uow, companyId, salesOrderId, lineIds, date);
  }

  @Override
  public PostedOrderLines postOrderLines(UnitOfWork uow, RequestContext rc, long salesOrderId, List<Long> lineIds,
      LocalDate date) {
    SalesOrderService.Posted posted = orders.pickUp(uow, rc, salesOrderId, lineIds, date);
    return new PostedOrderLines(posted.sale(), posted.depositApplied(), posted.done());
  }

  @Override
  public boolean cancelOrderLines(UnitOfWork uow, RequestContext rc, long salesOrderId, List<Long> lineIds,
      String reason) {
    return orders.cancelLines(uow, rc, salesOrderId, lineIds, reason);
  }

  @Override
  public List<Long> addOrderLines(UnitOfWork uow, RequestContext rc, long salesOrderId,
      List<OrderLineToPlace> lines, LocalDate date) {
    return orders.addLines(uow, rc, salesOrderId, lines, date);
  }

  @Override
  public PlacedOrder placeOrder(UnitOfWork uow, RequestContext rc, OrderToPlace order) {
    return orders.place(uow, rc, order);
  }

  @Override
  public AccountPayment payOnAccount(UnitOfWork uow, RequestContext rc, LedgerPayment payment) {
    if (payment.amount().signum() <= 0) {
      throw new IllegalArgumentException("A payment's amount is above zero: " + payment.amount());
    }
    long companyId = rc.companyId();
    Long receivables = loadSetup.execute(uow, companyId).map(PostingSetup::receivablesAccountId).orElse(null);
    if (receivables == null) {
      throw (ConflictException) new ConflictException("SALES_SETUP_INCOMPLETE",
          "The sales setup lacks the accounts this payment posts to: receivablesAccountId")
          .param("missing", List.of(SalesSetup.RECEIVABLES_ACCOUNT_ID.name()));
    }
    Instant now = clock.instant();
    long entryId = recordLedgerEntry.execute(uow, new CustomerLedgerRepository.NewEntry(companyId,
        payment.customerId(), payment.date(), null, LedgerEntryType.PAYMENT, payment.amount().negate(), null,
        payment.sourceType(), payment.sourceId(), payment.sourceNo(), null, null, now, rc.userId()));
    // no amounts asked: the oldest due date first (the decimals only check asked amounts)
    BigDecimal applied = applyEntry.execute(uow, new ApplyLedgerEntryOperation.Input(companyId, entryId, null,
        payment.date(), 2, "applications", now, rc.userId())).stream().map(LedgerApplications.Applied::amount)
        .reduce(BigDecimal.ZERO, BigDecimal::add);
    return new AccountPayment(entryId, receivables, applied);
  }

  @Override
  public Optional<CreditStanding> creditCheck(UnitOfWork uow, long companyId, long customerId, BigDecimal amount) {
    return credit.check(uow, companyId, customerId, amount);
  }

  @Override
  public LocalDate dueDate(UnitOfWork uow, long companyId, long customerId, LocalDate date) {
    return date.plusDays(credit.paymentDays(uow, companyId, customerId));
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
        refund.customerId(), refund.date(), null, LedgerEntryType.REFUND, refund.amount(), null, refund.sourceType(),
        refund.sourceId(), refund.sourceNo(), null, refund.appliedToEntryId(), clock.instant(), rc.userId()));
  }

  @Override
  public long recordDeposit(UnitOfWork uow, RequestContext rc, Deposit deposit) {
    if (deposit.amount().signum() <= 0) {
      throw new IllegalArgumentException("A deposit's amount is above zero: " + deposit.amount());
    }
    return recordLedgerEntry.execute(uow, new CustomerLedgerRepository.NewEntry(rc.companyId(),
        deposit.customerId(), deposit.date(), null, LedgerEntryType.DEPOSIT, deposit.amount().negate(), null,
        deposit.sourceType(), deposit.sourceId(), deposit.sourceNo(), deposit.customerOrderId(), null,
        clock.instant(), rc.userId()));
  }

  @Override
  public long recordDepositReturn(UnitOfWork uow, RequestContext rc, Deposit deposit) {
    if (deposit.amount().signum() <= 0) {
      throw new IllegalArgumentException("A deposit return's amount is above zero: " + deposit.amount());
    }
    java.time.Instant now = clock.instant();
    long id = recordLedgerEntry.execute(uow, new CustomerLedgerRepository.NewEntry(rc.companyId(),
        deposit.customerId(), deposit.date(), null, LedgerEntryType.DEPOSIT_RETURN, deposit.amount(), null,
        deposit.sourceType(), deposit.sourceId(), deposit.sourceNo(), deposit.customerOrderId(), null, now,
        rc.userId()));
    BigDecimal applied = applyDeposits.execute(uow, new ApplyDepositsOperation.Input(rc.companyId(),
        deposit.customerOrderId(), id, deposit.amount(), deposit.date(), now, rc.userId()));
    if (applied.compareTo(deposit.amount()) != 0) {
      throw new IllegalStateException("Customer order " + deposit.customerOrderId() + "'s deposits hold "
          + applied + ", not the " + deposit.amount() + " returned");
    }
    return id;
  }

  @Override
  public long recordPayment(UnitOfWork uow, RequestContext rc, LedgerPayment payment) {
    if (payment.amount().signum() <= 0) {
      throw new IllegalArgumentException("A payment's amount is above zero: " + payment.amount());
    }
    return recordLedgerEntry.execute(uow, new CustomerLedgerRepository.NewEntry(rc.companyId(),
        payment.customerId(), payment.date(), null, LedgerEntryType.PAYMENT, payment.amount().negate(), null,
        payment.sourceType(), payment.sourceId(), payment.sourceNo(), null, payment.appliedToEntryId(),
        clock.instant(), rc.userId()));
  }
}
