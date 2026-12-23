package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.List;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.JournalEntryRequest;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.LineRequest;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.OrderToPay;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.SessionAccounts;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.CompleteCustomerOrderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindOrderToPayOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadSessionAccountsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordFulfilmentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.events.CustomerOrderLinesPosted;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A customer order's sales order lines posted in the back office (§33.8,
 * §33.15 step 9e: a delivery), in the posting's transaction: the order
 * locked, the lines its sales order lines carry fulfilled with their
 * invoice, the deposits the posting applied added to the order with its new
 * status, and their GL entry: the deposits account debited, receivables
 * credited (409 POS_SETUP_INCOMPLETE without a deposits account, which rolls
 * the posting back). A pickup at the till does all this itself.
 */
public class PosDeliveryService {

  /** The GL source of a deposits application entry: the customer order. */
  static final String SOURCE = "pos.customer-order";

  private final FindOrderToPayOperation findOrder;
  private final RecordFulfilmentOperation recordFulfilment;
  private final LoadSessionAccountsOperation loadAccounts;
  private final GeneralLedgerApi generalLedger;
  private final CompleteCustomerOrderOperation completeOrder;
  private final Clock clock;

  public PosDeliveryService(FindOrderToPayOperation findOrder, RecordFulfilmentOperation recordFulfilment,
      LoadSessionAccountsOperation loadAccounts, GeneralLedgerApi generalLedger,
      CompleteCustomerOrderOperation completeOrder, Clock clock) {
    this.completeOrder = completeOrder;
    this.findOrder = findOrder;
    this.recordFulfilment = recordFulfilment;
    this.loadAccounts = loadAccounts;
    this.generalLedger = generalLedger;
    this.clock = clock;
  }

  public void onPosted(UnitOfWork uow, CustomerOrderLinesPosted e) {
    RequestContext rc = new RequestContext(e.requestId(), e.userId(), e.companyId(), Set.of());
    OrderToPay order = findOrder.execute(uow, new FindOrderToPayOperation.Input(e.companyId(),
        e.customerOrderId(), true)).orElseThrow(() -> new IllegalStateException("Customer order "
            + e.customerOrderId() + " is gone"));
    BigDecimal applied = e.depositApplied();
    if (applied.signum() > 0) {
      SessionAccounts accounts = loadAccounts.execute(uow, new LoadSessionAccountsOperation.Input(e.companyId()));
      if (accounts.depositsAccountId() == null) {
        throw (ConflictException) new ConflictException("POS_SETUP_INCOMPLETE",
            "The POS setup lacks the account deposits post to: depositsAccountId")
            .param("missing", List.of(PosSetup.DEPOSITS_ACCOUNT_ID.name()));
      }
      JournalEntryRequest entry = JournalEntryRequest.of(e.invoiceDate(), "Deposits on customer order "
          + order.orderNo() + " applied to invoice " + e.invoiceNo()).source(SOURCE, order.id(), order.orderNo())
          .line(LineRequest.debit(accounts.depositsAccountId(), applied))
          .line(LineRequest.credit(e.receivablesAccountId(), applied));
      try {
        generalLedger.post(uow, rc, entry);
      } catch (ValidationFailedException x) {
        List<String> problems = x.fieldErrors().stream().map(f -> f.code()).distinct().toList();
        throw (ConflictException) new ConflictException("JOURNAL_ENTRY_REFUSED",
            "The general ledger refused the deposits' entry (" + String.join(", ", problems)
                + "): check the POS setup's deposits account").param("problems", problems);
      }
    }
    recordFulfilment.execute(uow, new RecordFulfilmentOperation.Input(e.companyId(), order.id(), order.status(),
        order.depositApplied(), List.of(new RecordFulfilmentOperation.Invoiced(e.invoiceId(), e.invoiceNo(),
            e.orderLineIds())), e.invoiceDate(), applied, null, null, clock.instant(), e.userId(), e.requestId()));
    // done, nothing held: the order moves to the posted orders (§33.15 step 9f1)
    findOrder.execute(uow, new FindOrderToPayOperation.Input(e.companyId(), order.id(), true)).ifPresent(o ->
        completeOrder.execute(uow, new CompleteCustomerOrderOperation.Input(e.companyId(), o, clock.instant(),
            e.userId(), e.requestId())));
  }
}
