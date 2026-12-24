package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.JournalEntryRef;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.StoredCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.CompletingCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.CompletingLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.StoredPayment;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.Tender;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.SessionAccounts;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredSession;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.TillRegister;
import com.lesconstructionssapete.stempyerpserver.modules.pos.TillService.Till;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.CompleteCartOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.InsertCustomerOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.InsertCustomerOrderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCartOrderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindOrderToPayOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.AddCustomerOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.AddDepositOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordFulfilmentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.CompleteCustomerOrderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadChangeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordCancellationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindTenderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCompletionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadKeptByTenderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadReturnOriginalsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.SetPostedLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.OriginalLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadPaymentsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadSessionAccountsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordPaymentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.SettleCardPaymentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.VoidPaymentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterLinkKind;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterSourceType;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.PostedSale;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.Idempotency;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.NumberRequest;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR of paying for a cart and completing it at the till
 * (docs/ARCHITECTURE.md §33.4, §33.5, §33.13, §33.15 step 4d). Works at the
 * request's till, on its register's open cart, as PosCartService does; the
 * caller (PosCartController) checked pos.sale.make. Answers are the cart's
 * (PosCartService.answer): the cart, its checkout, no warnings.
 *
 * <ul>
 * <li><b>Pay</b>: a payment as it is taken, in cash, by cheque (number and
 * bank) or by card (standalone: the terminal's approval code and the last 4
 * digits; with a CardTerminal, the server gets both from it). Non-cash tenders
 * pay exactly; cash in whole nickels, rounded and given change when it settles
 * the cart (Tendering).</li>
 * <li><b>Void a payment</b> before the cart completes (a card's on the
 * terminal too).</li>
 * <li><b>Complete</b>, once paid, in one transaction: the receipt number
 * (gapless per register), the invoice created and posted (SalesApi.postSale:
 * stock, cost, commissions, its GL entry, its customer ledger entry), the
 * tenders' GL entry (§33.13) with the store's dimension, the payment in the
 * customer ledger, the sales register entry (§28.12), the cart COMPLETED.
 * Anything refused rolls everything back.</li>
 * </ul>
 *
 * <p>
 * A cart of returns (§33.10, §33.15 step 5a: its total below zero) is
 * refunded: each refund a payment below zero, on a tender type that may
 * refund. The tender types the original receipts were paid with take back
 * up to what they kept, less what earlier returns refunded on them; another
 * tender, or more, needs pos.refund.otherTender or an approval (recorded on
 * the payment). Completing it posts a credit note per original invoice and
 * location (SalesApi.postCredit: the stock back at the cost it left at), the
 * tenders' entry turned around, a refund per credit note in the customer
 * ledger, and one register entry below zero.
 *
 * <p>
 * Step 5c: a PRICE_ADJUSTMENT line is refunded as a return of its receipt
 * (the receipt's tenders), and posted as a PRICE credit of its invoice line
 * (no stock) on that invoice's credit note for the cart's location, after
 * every return of the invoice, as the cart priced it. A sale line's past
 * price goes onto its invoice line (priceDate, priceDateReasonCode).
 */
public class PosCheckoutService {

  /** The receipts' document type: gapless, one counter per register. */
  public static final String RECEIPT_TYPE = "pos.receipt";
  public static final String RECEIPT_REGISTER = "REGISTER";
  /** DocumentType key of customer order numbers (§33.15 step 9d1): a series per store. */
  public static final String ORDER_TYPE = "pos.customer-order";
  public static final String ORDER_STORE = "STORE";
  static final String PAY_SCOPE = "pos.cart.payment";
  static final String COMPLETE_SCOPE = "pos.cart.complete";

  /** A refund on a tender the original receipts weren't paid with, or beyond what they kept on it. */
  public static final String REFUND_OTHER_TENDER = "pos.refund.otherTender";
  /** A charge to the account of a customer who has none, or beyond their credit limit (§33.15 step 7c1). */
  public static final String ACCOUNT_OVER_LIMIT = "pos.account.overLimit";
  /** A cheque above its store's cheque limit (§33.5, §33.15 step 7c2). */
  public static final String CHEQUE_OVER_LIMIT = "pos.cheque.overLimit";
  /** Completing an order with a deposit below its store's minimum (§33.15 step 9d2). */
  public static final String DEPOSIT_OVERRIDE = "pos.customerOrder.depositOverride";

  private static final Pattern LAST4 = Pattern.compile("[0-9]{4}");

  private final UnitOfWorkFactory uowFactory;
  private final TillService tills;
  private final PosCartService carts;
  private final SalesApi sales;
  private final GeneralLedgerApi generalLedger;
  private final DocumentNumbers numbers;
  private final Idempotency idempotency;
  private final Clock clock;
  private final FindTenderOperation findTender;
  private final LoadPaymentsOperation loadPayments;
  private final RecordPaymentOperation recordPayment;
  private final VoidPaymentOperation voidPayment;
  private final LoadCompletionOperation loadCompletion;
  private final LoadSessionAccountsOperation loadAccounts;
  private final CompleteCartOperation completeCart;
  private final TillApprovals approvals;
  private final LoadReturnOriginalsOperation loadOriginals;
  private final LoadKeptByTenderOperation loadKept;
  private final SetPostedLinesOperation setPostedLines;
  private final CustomersApi customers;
  private final LoadCartOrderOperation loadCartOrder;
  private final InsertCustomerOrderOperation insertOrder;
  private final InsertCustomerOrderLinesOperation insertOrderLines;
  private final FindOrderToPayOperation findOrderToPay;
  private final AddDepositOperation addDeposit;
  private final PosPickupService pickups;
  private final LoadOrderLinesOperation loadOrderLines;
  private final RecordFulfilmentOperation recordFulfilment;
  private final PosOrderChangeService changes;
  private final LoadChangeOperation loadChange;
  private final RecordCancellationOperation recordCancellation;
  private final CompleteCustomerOrderOperation completeOrder;
  private final AddCustomerOrderLinesOperation addOrderLines;
  private final CardTerminal cardTerminal;
  private final SettleCardPaymentOperation settleCard;

  /** @param cardTerminal null: cards are standalone, the cashier records the approval */
  PosCheckoutService(UnitOfWorkFactory uowFactory, TillService tills, PosCartService carts, SalesApi sales,
      GeneralLedgerApi generalLedger, DocumentNumbers numbers, Idempotency idempotency, Clock clock,
      FindTenderOperation findTender, LoadPaymentsOperation loadPayments, RecordPaymentOperation recordPayment,
      VoidPaymentOperation voidPayment, LoadCompletionOperation loadCompletion,
      LoadSessionAccountsOperation loadAccounts, CompleteCartOperation completeCart, TillApprovals approvals,
      LoadReturnOriginalsOperation loadOriginals, LoadKeptByTenderOperation loadKept,
      SetPostedLinesOperation setPostedLines, CustomersApi customers, LoadCartOrderOperation loadCartOrder,
      InsertCustomerOrderOperation insertOrder, InsertCustomerOrderLinesOperation insertOrderLines,
      FindOrderToPayOperation findOrderToPay, AddDepositOperation addDeposit, PosPickupService pickups,
      LoadOrderLinesOperation loadOrderLines, RecordFulfilmentOperation recordFulfilment,
      PosOrderChangeService changes, LoadChangeOperation loadChange, RecordCancellationOperation recordCancellation,
      CompleteCustomerOrderOperation completeOrder, AddCustomerOrderLinesOperation addOrderLines,
      CardTerminal cardTerminal, SettleCardPaymentOperation settleCard) {
    this.settleCard = settleCard;
    this.cardTerminal = cardTerminal;
    this.addOrderLines = addOrderLines;
    this.uowFactory = uowFactory;
    this.tills = tills;
    this.carts = carts;
    this.sales = sales;
    this.generalLedger = generalLedger;
    this.numbers = numbers;
    this.idempotency = idempotency;
    this.clock = clock;
    this.findTender = findTender;
    this.loadPayments = loadPayments;
    this.recordPayment = recordPayment;
    this.voidPayment = voidPayment;
    this.loadCompletion = loadCompletion;
    this.loadAccounts = loadAccounts;
    this.completeCart = completeCart;
    this.approvals = approvals;
    this.loadOriginals = loadOriginals;
    this.loadKept = loadKept;
    this.setPostedLines = setPostedLines;
    this.customers = customers;
    this.loadCartOrder = loadCartOrder;
    this.insertOrder = insertOrder;
    this.insertOrderLines = insertOrderLines;
    this.findOrderToPay = findOrderToPay;
    this.addDeposit = addDeposit;
    this.pickups = pickups;
    this.loadOrderLines = loadOrderLines;
    this.recordFulfilment = recordFulfilment;
    this.changes = changes;
    this.loadChange = loadChange;
    this.recordCancellation = recordCancellation;
    this.completeOrder = completeOrder;
  }

  /** An answer, and whether it replays an earlier request (Idempotent-Replayed). */
  public record Answer(Map<String, Object> body, boolean replayed) {
  }

  // ---- pay ----

  /**
   * POST /pos/carts/{id}/payments {tenderTypeId, amount, reference, bank,
   * cardLast4}. 422: tenderTypeId INVALID_REFERENCE, DISABLED,
   * TENDER_NOT_SUPPORTED (gift cards and store credit, later), NO_CASH_DRAWER;
   * amount MUST_BE_POSITIVE, NOT_WHOLE_NICKELS (cash), CHANGE_NOT_ALLOWED
   * (a non-cash tender above what is left, param balance); reference and
   * bank REQUIRED for a cheque, reference and cardLast4 for a card
   * (cardLast4 INVALID_VALUE unless 4 digits), both NOT_APPLICABLE with a
   * card terminal, which gives them: the payment is then PENDING until it
   * answers (409 PAYMENT_PENDING for another one meanwhile); a field the tender doesn't
   * take NOT_APPLICABLE. 409 EMPTY_CART, ALREADY_PAID, CART_NOT_OPEN,
   * CART_OF_ANOTHER_REGISTER. With an Idempotency-Key, a retry answers the
   * cart as it is now, taking nothing.
   *
   * <p>
   * A cart below zero is refunded: {@code amount} is what is given back,
   * stored below zero. 422 tenderTypeId TENDER_NOT_REFUNDABLE; amount
   * REFUND_EXCEEDS_DUE (param due: no change is given on a refund);
   * refundTender: 403 PERMISSION_DENIED (pos.refund.otherTender) without an
   * approval, approval INVALID_APPROVAL.
   *
   * <p>
   * On account (§33.15 step 7c1): the cart's own customer, never the
   * walk-in (422 tenderTypeId CUSTOMER_REQUIRED), for a refund too (step
   * 7c2: given back to the account); {@code reference}, the customer's
   * purchase order, optional. On a sale, the customer is locked and their
   * balance, with what this cart already put on account and this amount,
   * checked against their credit limit: a customer without one is 422
   * tenderTypeId NO_CREDIT_ACCOUNT (param customerNo), one over it amount
   * CREDIT_LIMIT_EXCEEDED (params customerNo, limit, balance, amount,
   * available), unless the cashier holds pos.account.overLimit or the
   * payment is sent again with an approval (recorded on the payment).
   *
   * <p>
   * A payment on account (§33.15 step 7d, a cart with accountPayment and no
   * lines) is paid like a sale, in any tender but ON_ACCOUNT (422
   * tenderTypeId NOT_ON_ACCOUNT); cash gives change.
   *
   * <p>
   * A cheque above its store's cheque limit (§33.15 step 7c2) is 422 amount
   * CHEQUE_LIMIT_EXCEEDED (param limit) unless the cashier holds
   * pos.cheque.overLimit or the payment is sent again with an approval
   * (recorded on the payment).
   */
  public Answer pay(RequestContext rc, String deviceKey, long id, JsonNode body, String idempotencyHeader) {
    CheckoutForms.Pay form = CheckoutForms.pay(body);
    IdempotencyKey key = IdempotencyKey.fromHeader(rc.companyId(), rc.userId(), PAY_SCOPE + "." + id,
        idempotencyHeader);
    String hash = Idempotency.hash(TillApprovals.withoutApproval(body));
    refresh(rc, deviceKey, id);
    boolean replayed = uowFactory.execute(uow -> {
      try {
        return pay(uow, rc, deviceKey, id, form, key, hash);
      } finally {
        if (form.approval() != null) {
          form.approval().wipe();
        }
      }
    });
    return new Answer(carts.answer(rc, id, List.of()), replayed);
  }

  private boolean pay(UnitOfWork uow, RequestContext rc, String deviceKey, long id, CheckoutForms.Pay form,
      IdempotencyKey key, String hash) {
    if (key != null && idempotency.begin(uow, key, hash).isPresent()) {
      return true;
    }
    Till till = tills.till(uow, rc, deviceKey, false);
    StoredCart cart = carts.atTheTill(uow, rc, till, id);
    PosCartService.refuseQuote(cart);
    if (cart.lines() == 0 && !cart.isAccountPayment() && !cart.isOrderPayment() && !cart.isPickup()
        && !cart.isChange()) {
      throw new ConflictException("EMPTY_CART", "The cart has no lines: nothing to pay for");
    }
    Tender tender = checkTender(uow, rc, till.register(), form);
    List<StoredPayment> payments = payments(uow, rc, id);
    PosCartService.refusePending(payments);
    Tendering.State state = Tendering.of(cart.total(), CheckoutViews.approved(payments));
    if (state.settled()) {
      throw new ConflictException("ALREADY_PAID", "The cart is paid: complete it");
    }
    boolean refund = cart.total().signum() < 0;
    Validation v = Validation.check();
    boolean cash = tender.kind() == TenderKind.CASH;
    boolean onAccount = tender.kind() == TenderKind.ON_ACCOUNT;
    if (onAccount && cart.isAccountPayment()) {
      v.add("tenderTypeId", "NOT_ON_ACCOUNT", "a payment on account is paid in money, not on account");
    } else if (onAccount && (cart.isOrder() || cart.isOrderPayment())) {
      v.add("tenderTypeId", "NOT_ON_ACCOUNT", "a deposit is paid in money, not on account");
    } else if (onAccount && cart.isChange()) {
      v.add("tenderTypeId", "NOT_ON_ACCOUNT", "a change of an order is paid, or given back, in money");
    } else if (onAccount && (cart.customerId() == null
        || cart.customerId() == till.register().walkInCustomerId())) {
      v.add("tenderTypeId", "CUSTOMER_REQUIRED", "on account is a customer's: choose them first");
    } else if (refund) {
      BigDecimal due = (cash ? state.cashDue() : state.balance()).negate();
      if (!tender.mayRefund()) {
        v.add("tenderTypeId", "TENDER_NOT_REFUNDABLE", "tender type " + tender.code() + " doesn't refund",
            Validation.params("code", tender.code()));
      } else if (form.amount().signum() == 0) {
        v.add("amount", "MUST_BE_POSITIVE", "must be above zero");
      } else if (form.amount().compareTo(due) > 0) {
        v.add("amount", "REFUND_EXCEEDS_DUE", "is more than the " + due.toPlainString() + " to give back",
            Validation.params("due", due));
      }
    } else if (!cash && form.amount().signum() == 0 || cash && form.amount().signum() == 0
        && state.cashDue().signum() > 0) {
      v.add("amount", "MUST_BE_POSITIVE", "must be above zero");
    } else if (!cash && form.amount().compareTo(state.balance()) > 0) {
      v.add("amount", "CHANGE_NOT_ALLOWED", "is more than the " + state.balance().toPlainString()
          + " left to pay: only cash gives change", Validation.params("balance", state.balance()));
    }
    v.throwIfInvalid();
    Long approvedBy = refund ? refundApprover(uow, rc, till, cart, tender, form, payments)
        : onAccount ? accountApprover(uow, rc, till, cart.customerId(), onAccount(payments).add(form.amount()),
            form.approval())
        : tender.kind() == TenderKind.CHEQUE ? chequeApprover(uow, rc, till, form) : null;
    // the terminal answers later: refresh
    boolean toTerminal = tender.kind() == TenderKind.CARD && cardTerminal != null;
    long paymentId = recordPayment.execute(uow, new RecordPaymentOperation.Input(
        new PosCheckoutRepository.NewPayment(rc.companyId(), id, tender.id(),
            refund ? form.amount().negate() : form.amount(), form.reference(), form.bank(), form.cardLast4(),
            toTerminal ? PaymentStatus.PENDING : PaymentStatus.APPROVED,
            tills.employee(rc), approvedBy, clock.instant(), rc.userId()), rc.requestId()));
    if (key != null) {
      idempotency.complete(uow, key, String.valueOf(paymentId));
    }
    return false;
  }

  /**
   * Who approved charging {@code amount} in all to the customer's account at
   * this cart (§33.15 step 7c1): null when their credit allows it or the
   * cashier holds pos.account.overLimit; else the approver, or the reason as
   * a 422 (no approval sent): tenderTypeId NO_CREDIT_ACCOUNT, amount
   * CREDIT_LIMIT_EXCEEDED. The customer stays locked until the request ends.
   */
  private Long accountApprover(UnitOfWork uow, RequestContext rc, Till till, long customerId, BigDecimal amount,
      TillApprovals.Approval approval) {
    SalesApi.CreditStanding standing = creditStanding(uow, rc, customerId, amount);
    if (standing.ok() || rc.hasPermission(ACCOUNT_OVER_LIMIT)) {
      return null;
    }
    if (approval == null) {
      Validation v = Validation.check();
      String customerNo = customerNo(uow, rc, customerId);
      if (standing.outcome() == SalesApi.CreditOutcome.NO_ACCOUNT) {
        v.add("tenderTypeId", "NO_CREDIT_ACCOUNT", "customer " + customerNo + " has no credit limit: they don't "
            + "buy on account", Validation.params("customerNo", customerNo));
      } else {
        v.add("amount", "CREDIT_LIMIT_EXCEEDED", money(amount).toPlainString() + " on account takes customer "
            + customerNo + "'s balance of " + money(standing.balance()).toPlainString()
            + " over their credit limit of " + money(standing.limit()).toPlainString(),
            Validation.params("customerNo", customerNo, "limit", money(standing.limit()), "balance",
                money(standing.balance()), "amount", money(amount), "available", money(standing.available())));
      }
      v.throwIfInvalid();
    }
    return approvals.approver(uow, till, rc.companyId(), approval, ACCOUNT_OVER_LIMIT).id();
  }

  /**
   * Who approved a cheque above the store's cheque limit: null within it (or
   * no limit), or when the cashier holds pos.cheque.overLimit; else the
   * approver, or 422 amount CHEQUE_LIMIT_EXCEEDED (param limit) without an
   * approval.
   */
  private Long chequeApprover(UnitOfWork uow, RequestContext rc, Till till, CheckoutForms.Pay form) {
    BigDecimal limit = till.register().chequeLimit();
    if (limit == null || form.amount().compareTo(limit) <= 0 || rc.hasPermission(CHEQUE_OVER_LIMIT)) {
      return null;
    }
    if (form.approval() == null) {
      Validation v = Validation.check();
      v.add("amount", "CHEQUE_LIMIT_EXCEEDED", "is above the store's cheque limit of "
          + money(limit).toPlainString() + ": an approval is needed", Validation.params("limit", money(limit)));
      v.throwIfInvalid();
    }
    return approvals.approver(uow, till, rc.companyId(), form.approval(), CHEQUE_OVER_LIMIT).id();
  }

  /** The customer's credit with {@code amount} more, the customer locked (SalesApi.creditCheck). */
  private SalesApi.CreditStanding creditStanding(UnitOfWork uow, RequestContext rc, long customerId,
      BigDecimal amount) {
    return sales.creditCheck(uow, rc.companyId(), customerId, amount).orElseThrow(() -> {
      Validation v = Validation.check();
      v.add("tenderTypeId", "CUSTOMER_REQUIRED", "the cart's customer is gone: choose a customer");
      return new ValidationFailedException("The cart's customer can't buy on account", v.errors());
    });
  }

  private String customerNo(UnitOfWork uow, RequestContext rc, long customerId) {
    return customers.customer(uow, rc.companyId(), customerId).map(CustomersApi.CustomerInfo::customerNo)
        .orElse(String.valueOf(customerId));
  }

  /** What a cart's approved ON_ACCOUNT payments charge to the account. */
  private static BigDecimal onAccount(List<StoredPayment> payments) {
    BigDecimal out = BigDecimal.ZERO;
    for (StoredPayment p : payments) {
      if (p.status() == PaymentStatus.APPROVED && p.kind() == TenderKind.ON_ACCOUNT) {
        out = out.add(p.amount());
      }
    }
    return out;
  }

  private static BigDecimal money(BigDecimal amount) {
    return amount == null ? null : amount.setScale(2, java.math.RoundingMode.HALF_UP);
  }

  /**
   * Who approved a refund on {@code tender} (a cart below zero, §33.10):
   * null when no approval is needed, else the approval's employee (403
   * PERMISSION_DENIED pos.refund.otherTender without one).
   *
   * <p>
   * A post-void goes back exactly to its receipt's tenders: each tender type
   * the receipt kept takes back at most what it kept (less what a price
   * adjustment of it refunded there, step 5c), less this cart's refunds on it (422 tenderTypeId NOT_AN_ORIGINAL_TENDER, amount
   * REFUND_EXCEEDS_TENDER with param left); no approval opens another.
   *
   * <p>
   * Otherwise each tender type takes back what the receipts its cart's
   * returns come from still hold on it (what they kept, less earlier
   * returns' refunds), and the total of the returns without a receipt may go
   * to any tender (§33.15 step 5b). A refund that takes this cart's refunds
   * beyond what their tenders hold by more than that, and by more than they
   * already were (an approval given before stands), needs
   * pos.refund.otherTender or an approval.
   *
   * <p>
   * The account first (§33.15 step 7c2): while the receipts' ON_ACCOUNT
   * tenders still hold something this cart hasn't given back to them, a
   * refund on another tender is 422 tenderTypeId ACCOUNT_FIRST (param left)
   * unless the cashier holds pos.refund.otherTender or sends an approval:
   * what the customer still owes is reduced before money goes out.
   */
  private Long refundApprover(UnitOfWork uow, RequestContext rc, Till till, StoredCart cart, Tender tender,
      CheckoutForms.Pay form, List<StoredPayment> payments) {
    Map<Long, BigDecimal> refunded = new LinkedHashMap<>(); // this cart's refunds per tender, above zero
    for (StoredPayment p : payments) {
      if (p.status() == PaymentStatus.APPROVED) {
        refunded.merge(p.tenderTypeId(), p.amount().negate(), BigDecimal::add);
      }
    }
    if (cart.isChange()) { // §33.15 step 9f1: a deposit goes back to the tenders that paid it
      List<Long> depositCarts = loadChange.execute(uow, new LoadChangeOperation.Input(rc.companyId(), cart.id()))
          .map(LoadChangeOperation.Output::depositCarts).orElse(List.of());
      Map<Long, BigDecimal> held = depositCarts.isEmpty() ? Map.of() : loadKept.execute(uow,
          new LoadKeptByTenderOperation.Input(rc.companyId(), depositCarts));
      BigDecimal before = beyond(refunded, held);
      refunded.merge(tender.id(), form.amount(), BigDecimal::add);
      if (beyond(refunded, held).compareTo(before) <= 0) {
        return null;
      }
      return approvals.requireOrApprove(uow, rc, till, REFUND_OTHER_TENDER, form.approval());
    }
    if (cart.postVoidOfId() != null) {
      BigDecimal kept = loadKept.execute(uow, new LoadKeptByTenderOperation.Input(rc.companyId(),
          List.of(cart.postVoidOfId()))).get(tender.id());
      Validation v = Validation.check();
      if (kept == null || kept.signum() <= 0) {
        v.add("tenderTypeId", "NOT_AN_ORIGINAL_TENDER", "a post-void goes back to its receipt's tenders, not "
            + tender.code(), Validation.params("code", tender.code()));
      } else {
        BigDecimal left = kept.subtract(refunded.getOrDefault(tender.id(), BigDecimal.ZERO));
        if (form.amount().compareTo(left) > 0) {
          v.add("amount", "REFUND_EXCEEDS_TENDER", "is more than the " + left.toPlainString() + " the receipt "
              + "kept on " + tender.code(), Validation.params("left", left, "code", tender.code()));
        }
      }
      v.throwIfInvalid();
      return null;
    }
    List<CompletingLine> lines = loadCompletion.execute(uow, new LoadCompletionOperation.Input(rc.companyId(),
        cart.id())).orElseThrow().lines();
    List<Long> returned = lines.stream().filter(l -> l.kind() != LineKind.SALE && l.returnOfLineId() != null)
        .map(CompletingLine::returnOfLineId).distinct().toList();
    BigDecimal free = BigDecimal.ZERO; // the returns without a receipt: any tender
    for (CompletingLine l : lines) {
      if (l.kind() == LineKind.RETURN && l.returnOfLineId() == null) {
        free = free.subtract(l.lineAmount().add(l.taxAmount()));
      }
    }
    List<Long> receipts = returned.isEmpty() ? List.of() : loadOriginals.execute(uow,
        new LoadReturnOriginalsOperation.Input(rc.companyId(), returned)).values().stream()
        .map(OriginalLine::transactionId).distinct().toList();
    Map<Long, BigDecimal> held = receipts.isEmpty() ? Map.of() : loadKept.execute(uow,
        new LoadKeptByTenderOperation.Input(rc.companyId(), receipts));
    if (tender.kind() != TenderKind.ON_ACCOUNT) {
      BigDecimal accountLeft = BigDecimal.ZERO;
      for (Map.Entry<Long, BigDecimal> e : held.entrySet()) {
        boolean account = findTender.execute(uow, new FindTenderOperation.Input(rc.companyId(), e.getKey()))
            .map(t -> t.kind() == TenderKind.ON_ACCOUNT).orElse(false);
        if (account) {
          accountLeft = accountLeft.add(e.getValue().subtract(refunded.getOrDefault(e.getKey(), BigDecimal.ZERO))
              .max(BigDecimal.ZERO));
        }
      }
      if (accountLeft.signum() > 0 && !rc.hasPermission(REFUND_OTHER_TENDER)) {
        if (form.approval() == null) {
          Validation v = Validation.check();
          v.add("tenderTypeId", "ACCOUNT_FIRST", money(accountLeft).toPlainString() + " goes back to the "
              + "customer's account first", Validation.params("left", money(accountLeft)));
          v.throwIfInvalid();
        }
        // the same approval covers any other tender
        return approvals.approver(uow, till, rc.companyId(), form.approval(), REFUND_OTHER_TENDER).id();
      }
    }
    BigDecimal before = beyond(refunded, held);
    refunded.merge(tender.id(), form.amount(), BigDecimal::add);
    BigDecimal after = beyond(refunded, held);
    if (after.compareTo(before) <= 0 || after.compareTo(free) <= 0) {
      return null;
    }
    return approvals.requireOrApprove(uow, rc, till, REFUND_OTHER_TENDER, form.approval());
  }

  /** How much refunds go beyond what their tenders hold, over all tenders. */
  private static BigDecimal beyond(Map<Long, BigDecimal> refunded, Map<Long, BigDecimal> held) {
    BigDecimal out = BigDecimal.ZERO;
    for (Map.Entry<Long, BigDecimal> e : refunded.entrySet()) {
      out = out.add(e.getValue().subtract(held.getOrDefault(e.getKey(), BigDecimal.ZERO)).max(BigDecimal.ZERO));
    }
    return out;
  }

  /** The tender type, and what its kind requires of the payment (422 on every problem). */
  private Tender checkTender(UnitOfWork uow, RequestContext rc, TillRegister register, CheckoutForms.Pay form) {
    Validation v = Validation.check();
    Tender tender = findTender.execute(uow, new FindTenderOperation.Input(rc.companyId(), form.tenderTypeId()))
        .filter(Tender::isLive).orElse(null);
    if (tender == null) {
      v.add("tenderTypeId", "INVALID_REFERENCE", "no such tender type");
    } else if (!tender.isEnabled()) {
      v.add("tenderTypeId", "DISABLED", "tender type " + tender.code() + " is disabled",
          Validation.params("code", tender.code()));
    } else {
      switch (tender.kind()) {
        case CASH -> {
          if (!register.hasCashDrawer()) {
            v.add("tenderTypeId", "NO_CASH_DRAWER", "register " + register.code() + " takes no cash");
          }
          if (!Tendering.isWholeNickels(form.amount())) {
            v.add("amount", "NOT_WHOLE_NICKELS", "cash is handed over in multiples of 0.05",
                Validation.params("multiple", Tendering.NICKEL));
          }
          notApplicable(v, "reference", form.reference());
          notApplicable(v, "bank", form.bank());
          notApplicable(v, "cardLast4", form.cardLast4());
        }
        case CHEQUE -> {
          v.required("reference", form.reference());
          v.required("bank", form.bank());
          notApplicable(v, "cardLast4", form.cardLast4());
        }
        case CARD -> {
          if (cardTerminal != null) {
            notApplicable(v, "reference", form.reference());
            notApplicable(v, "cardLast4", form.cardLast4());
          } else {
            v.required("reference", form.reference());
            requireLast4(v, form.cardLast4());
          }
          notApplicable(v, "bank", form.bank());
        }
        case ON_ACCOUNT -> {
          notApplicable(v, "bank", form.bank());
          notApplicable(v, "cardLast4", form.cardLast4());
        }
        case GIFT_CARD, STORE_CREDIT -> v.add("tenderTypeId", "TENDER_NOT_SUPPORTED", "tender type "
            + tender.code() + " (" + tender.kind() + ") isn't taken yet", Validation.params("code", tender.code(),
                "kind", tender.kind().name()));
      }
    }
    v.throwIfInvalid();
    return tender;
  }

  private static void requireLast4(Validation v, String last4) {
    if (last4 == null) {
      v.required("cardLast4", null);
    } else if (!LAST4.matcher(last4).matches()) {
      v.add("cardLast4", "INVALID_VALUE", "must be the card's last 4 digits");
    }
  }

  private static void notApplicable(Validation v, String field, String value) {
    if (value != null) {
      v.add(field, "NOT_APPLICABLE", "this tender type doesn't take it");
    }
  }

  // ---- void a payment ----

  /**
   * POST /pos/carts/{id}/payments/{paymentId}/void: an approved payment of
   * the register's open cart taken back (404 NOT_FOUND for another cart's;
   * 409 PAYMENT_NOT_APPROVED, param status). A card payment is voided on the
   * terminal too: by the cashier when standalone, else by the server (409
   * VOID_REFUSED when the terminal refuses: the payment stays approved).
   */
  public Map<String, Object> voidPayment(RequestContext rc, String deviceKey, long id, long paymentId) {
    refresh(rc, deviceKey, id);
    uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      carts.atTheTill(uow, rc, till, id);
      StoredPayment payment = payment(uow, rc, id, paymentId);
      if (payment.status() != PaymentStatus.APPROVED) {
        throw (ConflictException) new ConflictException("PAYMENT_NOT_APPROVED", "The payment is "
            + payment.status()).param("status", payment.status().name());
      }
      if (cardTerminal != null && payment.kind() == TenderKind.CARD
          && !cardTerminal.voidPayment(payment.amount())) {
        throw new ConflictException("VOID_REFUSED", "The terminal refused to void the payment: it stays approved");
      }
      voidPayment.execute(uow, new VoidPaymentOperation.Input(rc.companyId(), paymentId, tills.employee(rc),
          clock.instant(), rc.userId(), rc.requestId()));
      return null;
    });
    return carts.answer(rc, id, List.of());
  }

  // ---- a payment on the card terminal ----

  /**
   * GET /pos/carts/{id}/payments/{paymentId}: the cart's answer, the terminal
   * asked first for a pending payment (404 NOT_FOUND for another cart's).
   * Any status but PENDING is final, but for a void.
   */
  public Map<String, Object> payment(RequestContext rc, String deviceKey, long id, long paymentId) {
    refresh(rc, deviceKey, id);
    Map<String, Object> answer = carts.get(rc, deviceKey, id);
    uowFactory.executeReadOnly(uow -> payment(uow, rc, id, paymentId));
    return answer;
  }

  /**
   * POST /pos/carts/{id}/payments/{paymentId}/cancel: a payment the terminal
   * hasn't answered, called off (404 NOT_FOUND; 409 PAYMENT_NOT_PENDING,
   * param status, when it answered first).
   */
  public Map<String, Object> cancelPayment(RequestContext rc, String deviceKey, long id, long paymentId) {
    refresh(rc, deviceKey, id);
    uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      carts.atTheTill(uow, rc, till, id);
      StoredPayment payment = payment(uow, rc, id, paymentId);
      if (payment.status() != PaymentStatus.PENDING) {
        throw (ConflictException) new ConflictException("PAYMENT_NOT_PENDING", "The payment is "
            + payment.status()).param("status", payment.status().name());
      }
      settleCard.execute(uow, new SettleCardPaymentOperation.Input(rc.companyId(), paymentId,
          PaymentStatus.CANCELLED, null, null, null, clock.instant(), rc.userId(), rc.requestId()));
      return null;
    });
    return carts.answer(rc, id, List.of());
  }

  /**
   * Settles the cart's pending payment if the terminal has answered, in a
   * transaction of its own: what it answered stays, whatever becomes of the
   * request.
   */
  private void refresh(RequestContext rc, String deviceKey, long id) {
    if (cardTerminal == null || uowFactory.executeReadOnly(uow -> pending(uow, rc, id)).isEmpty()) {
      return;
    }
    uowFactory.execute(uow -> {
      carts.atTheTill(uow, rc, tills.till(uow, rc, deviceKey, false), id);
      for (StoredPayment p : pending(uow, rc, id)) { // read again, the cart locked
        Instant now = clock.instant();
        CardTerminal.Answer a = cardTerminal.answer(p.amount(), p.createdAt(), now);
        if (a.status() != PaymentStatus.PENDING) {
          settleCard.execute(uow, new SettleCardPaymentOperation.Input(rc.companyId(), p.id(), a.status(),
              a.reference(), a.cardLast4(), a.message(), now, rc.userId(), rc.requestId()));
        }
      }
      return null;
    });
  }

  private List<StoredPayment> pending(UnitOfWork uow, RequestContext rc, long id) {
    return payments(uow, rc, id).stream().filter(p -> p.status() == PaymentStatus.PENDING).toList();
  }

  private StoredPayment payment(UnitOfWork uow, RequestContext rc, long id, long paymentId) {
    return payments(uow, rc, id).stream().filter(p -> p.id() == paymentId).findFirst()
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Payment " + paymentId + " not found"));
  }

  // ---- complete ----

  /**
   * POST /pos/carts/{id}/complete {version}: the paid cart becomes a posted
   * invoice and its receipt. 409 EMPTY_CART, BALANCE_DUE (params balance,
   * cashDue), VERSION_CONFLICT, POS_SETUP_INCOMPLETE (param missing: the till's
   * cashAccountId, a tender's glAccountId, roundingAccountId),
   * JOURNAL_ENTRY_REFUSED, CART_TOTAL_CHANGED (the invoice's taxes came out
   * otherwise: change the cart to price it again), and posting's refusals
   * (SALES_SETUP_INCOMPLETE, INVENTORY_SETUP_INCOMPLETE, INSUFFICIENT_STOCK,
   * PERIOD_CLOSED, 422 on the lines...). With an Idempotency-Key, a retry
   * after a timeout answers the completed cart, posting nothing twice.
   *
   * <p>
   * A sale on account (§33.15 step 7c1) is checked again, the customer
   * locked: unless one of its ON_ACCOUNT payments was approved or the
   * cashier holds pos.account.overLimit, a balance that moved since is 409
   * NO_CREDIT_ACCOUNT or CREDIT_LIMIT_EXCEEDED (void the payment and take it
   * again, with an approval). The invoice is due on the customer's terms,
   * its payment in the customer ledger is what was paid other than on
   * account (none when all was), so the invoice stays open for the rest; the
   * tenders' entry credits receivables only with what was paid. The cart
   * keeps what went on account, the due date and the customer's balance
   * after, for its receipt.
   *
   * <p>
   * Given back to the account (a refund on ON_ACCOUNT, step 7c2): no check;
   * each credit note, as it posts, is applied to its invoice's open amount
   * (SalesApi.postCredit), and no refund is written in the customer ledger
   * for what went back to the account (the credit notes in order), so it
   * reduces what the customer owes, or stays open as a credit when the
   * invoice was paid. The cart keeps the amount (below zero) and the balance
   * after; no due date.
   *
   * <p>
   * A payment on account (§33.15 step 7d) completes without an invoice: see
   * completeAccountPayment.
   */
  public Answer complete(RequestContext rc, String deviceKey, long id, JsonNode body, String idempotencyHeader) {
    CheckoutForms.Complete form = CheckoutForms.complete(body);
    IdempotencyKey key = IdempotencyKey.fromHeader(rc.companyId(), rc.userId(), COMPLETE_SCOPE + "." + id,
        idempotencyHeader);
    String hash = Idempotency.hash(TillApprovals.withoutApproval(body));
    refresh(rc, deviceKey, id);
    try {
      return complete(rc, deviceKey, id, form, key, hash);
    } finally {
      if (form.approval() != null) {
        form.approval().wipe();
      }
    }
  }

  private Answer complete(RequestContext rc, String deviceKey, long id, CheckoutForms.Complete form,
      IdempotencyKey key, String hash) {
    boolean replayed = uowFactory.execute(uow -> {
      if (key != null && idempotency.begin(uow, key, hash).isPresent()) {
        return true;
      }
      // the register locked: its receipts are numbered one after the other
      Till till = tills.till(uow, rc, deviceKey, true);
      TillRegister register = till.register();
      StoredSession session = tills.openSession(uow, rc, register, false);
      StoredCart stored = carts.atTheTill(uow, rc, till, id);
      PosCartService.refuseQuote(stored);
      PosCartService.refusePending(payments(uow, rc, id));
      if (form.version() != null && form.version() != stored.version()) {
        throw new ConflictException("VERSION_CONFLICT", "The cart changed since it was read");
      }
      if (stored.isChange()) {
        String receiptNo = completeChange(uow, rc, till, session, stored, form.approval());
        if (key != null) {
          idempotency.complete(uow, key, receiptNo);
        }
        return false;
      }
      if (stored.isPickup()) {
        String receiptNo = completePickup(uow, rc, register, session, stored);
        if (key != null) {
          idempotency.complete(uow, key, receiptNo);
        }
        return false;
      }
      if (stored.isOrderPayment()) {
        String receiptNo = completeOrderPayment(uow, rc, register, session, stored);
        if (key != null) {
          idempotency.complete(uow, key, receiptNo);
        }
        return false;
      }
      if (stored.isAccountPayment()) {
        String receiptNo = completeAccountPayment(uow, rc, register, session, stored);
        if (key != null) {
          idempotency.complete(uow, key, receiptNo);
        }
        return false;
      }
      if (stored.lines() == 0) {
        throw new ConflictException("EMPTY_CART", "The cart has no lines: void it instead");
      }
      LoadCompletionOperation.Output loaded = loadCompletion.execute(uow, new LoadCompletionOperation.Input(
          rc.companyId(), id)).orElseThrow();
      CompletingCart cart = loaded.cart();
      List<StoredPayment> approved = payments(uow, rc, id).stream()
          .filter(p -> p.status() == PaymentStatus.APPROVED).toList();
      if (stored.isOrder()) {
        String receiptNo = completeOrder(uow, rc, till, session, stored, loaded, approved, form.approval());
        if (key != null) {
          idempotency.complete(uow, key, receiptNo);
        }
        return false;
      }
      Tendering.State state = Tendering.of(cart.total(), CheckoutViews.approved(approved));
      if (!state.settled()) {
        throw (ConflictException) new ConflictException("BALANCE_DUE", "The cart isn't paid: "
            + state.balance().toPlainString() + " is left").param("balance", state.balance())
            .param("cashDue", state.cashDue());
      }
      SessionAccounts accounts = loadAccounts.execute(uow, new LoadSessionAccountsOperation.Input(
          rc.companyId()));
      Map<Long, BigDecimal> kept = kept(register, approved, state, accounts);
      Long chosenCustomer = cart.customerId();
      long cartCustomer = chosenCustomer != null ? chosenCustomer : register.walkInCustomerId();
      BigDecimal onAccount = onAccount(approved);
      BigDecimal balanceAfter = null;
      if (onAccount.signum() > 0) {
        balanceAfter = checkAccount(uow, rc, cartCustomer, onAccount, approved).add(onAccount);
      } else if (onAccount.signum() < 0) { // given back to the account: no check, the balance only
        balanceAfter = creditStanding(uow, rc, cartCustomer, BigDecimal.ZERO).balance().add(onAccount);
      }

      // the receipt, then the invoice for the sales and the credit notes for the returns under it
      LocalDate date = session.businessDate();
      List<CompletingLine> lines = loaded.lines();
      List<CompletingLine> sold = lines.stream().filter(l -> l.kind() == LineKind.SALE).toList();
      List<CompletingLine> withReceipt = lines.stream().filter(l -> l.kind() != LineKind.SALE
          && l.returnOfLineId() != null).toList();
      List<CompletingLine> noReceipt = lines.stream().filter(l -> l.kind() == LineKind.RETURN
          && l.returnOfLineId() == null).toList();
      String receiptNo = numbers.next(uow, NumberRequest.of(rc.companyId(), RECEIPT_TYPE)
          .param(RECEIPT_REGISTER, String.valueOf(register.id())));
      LocalDate dueDate = onAccount.signum() > 0 ? sales.dueDate(uow, rc.companyId(), cartCustomer, date) : null;
      Map<Long, Long> postedLines = new LinkedHashMap<>();
      PostedSale invoice = null;
      if (!sold.isEmpty()) {
        invoice = sales.postSale(uow, rc, sale(cart, sold, cartCustomer, date, receiptNo, dueDate));
        mapPosted(sold, invoice, postedLines);
      }
      List<PostedSale> credits = new ArrayList<>();
      if (!withReceipt.isEmpty()) {
        credits.addAll(credits(uow, rc, cart, withReceipt, date, receiptNo, postedLines));
      }
      if (!noReceipt.isEmpty()) {
        credits.addAll(noReceiptCredits(uow, rc, cart, noReceipt, cartCustomer, date, receiptNo, postedLines));
      }
      List<PostedSale> documents = new ArrayList<>();
      if (invoice != null) {
        documents.add(invoice);
      }
      documents.addAll(credits);
      BigDecimal posted = invoice == null ? BigDecimal.ZERO : invoice.total();
      for (PostedSale c : credits) {
        posted = posted.subtract(c.total());
      }
      if (posted.compareTo(cart.total()) != 0) {
        throw (ConflictException) new ConflictException("CART_TOTAL_CHANGED", "The posted total is "
            + posted.toPlainString() + ", not the cart's " + cart.total().toPlainString()
            + ": change the cart to price it again").param("invoiceTotal", posted)
            .param("cartTotal", cart.total());
      }
      long customerId = documents.get(0).customerId();

      // the tenders' entry, each document settled in the customer ledger, the register entry
      Map<Long, BigDecimal> receivables = new LinkedHashMap<>();
      documents.forEach(d -> receivables.merge(d.receivablesAccountId(), d.amounts().total(), BigDecimal::add));
      if (onAccount.signum() != 0) { // what stays on the account moves no money
        receivables.merge(documents.get(0).receivablesAccountId(), onAccount.negate(), BigDecimal::add);
      }
      BigDecimal toAccount = onAccount.signum() < 0 ? onAccount.negate() : BigDecimal.ZERO; // what credits keep
      JournalEntryRef entry = postTenders(uow, rc, register, CheckoutJournal.tenders(date, id, receiptNo,
          names(invoice, credits), kept, state.cashRounding(), accounts.roundingAccountId(), receivables));
      List<SalesApi.RegisterLink> links = new ArrayList<>();
      List<SalesApi.RegisterLink> ledgerLinks = new ArrayList<>();
      BigDecimal gross = BigDecimal.ZERO, discount = BigDecimal.ZERO, net = BigDecimal.ZERO, tax = BigDecimal.ZERO,
          total = BigDecimal.ZERO;
      for (PostedSale d : documents) {
        boolean credit = d != invoice;
        BigDecimal settled;
        if (credit) { // given back to the account: the credit note stays applied, no refund for that part
          BigDecimal backToAccount = toAccount.min(d.amounts().total().abs());
          toAccount = toAccount.subtract(backToAccount);
          settled = d.amounts().total().abs().subtract(backToAccount);
        } else {
          settled = d.amounts().total().subtract(onAccount.max(BigDecimal.ZERO));
        }
        links.add(new SalesApi.RegisterLink(credit ? RegisterLinkKind.CREDIT_NOTE : RegisterLinkKind.INVOICE,
            d.invoiceId(), d.invoiceNo()));
        links.add(new SalesApi.RegisterLink(RegisterLinkKind.GL_ENTRY, d.journalEntryId(), d.journalEntryNo()));
        ledgerLinks.add(new SalesApi.RegisterLink(RegisterLinkKind.CUSTOMER_LEDGER_ENTRY, d.ledgerEntryId(),
            d.invoiceNo()));
        if (settled.signum() > 0) { // all on account: no payment, the invoice stays open in full
          SalesApi.LedgerPayment money = new SalesApi.LedgerPayment(d.customerId(), date,
              RegisterSourceType.POS_TRANSACTION, id, receiptNo, settled, d.ledgerEntryId());
          long moneyEntry = credit ? sales.recordRefund(uow, rc, money) : sales.recordPayment(uow, rc, money);
          ledgerLinks.add(new SalesApi.RegisterLink(RegisterLinkKind.CUSTOMER_LEDGER_ENTRY, moneyEntry,
              receiptNo));
        }
        SalesApi.RegisterAmounts a = d.amounts();
        gross = gross.add(a.gross());
        discount = discount.add(a.discount());
        net = net.add(a.net());
        tax = tax.add(a.tax());
        total = total.add(a.total());
      }
      if (entry != null) {
        links.add(new SalesApi.RegisterLink(RegisterLinkKind.GL_ENTRY, entry.id(), entry.entryNo()));
      }
      links.addAll(ledgerLinks);
      long registerEntry = sales.register(uow, rc, new SalesApi.RegisterEntry(date,
          RegisterSourceType.POS_TRANSACTION, id, receiptNo, customerId, null, null, register.storeSiteId(),
          rc.userId(), new SalesApi.RegisterAmounts(gross, discount, net, tax, total, BigDecimal.ZERO,
              BigDecimal.ZERO, state.kept().subtract(onAccount), state.change(), state.cashRounding(),
              onAccount), links));

      setPostedLines.execute(uow, new SetPostedLinesOperation.Input(rc.companyId(), postedLines));
      Instant now = clock.instant();
      completeCart.execute(uow, new CompleteCartOperation.Input(new PosCheckoutRepository.Completion(
          rc.companyId(), id, receiptNo, date, now, tills.employee(rc), customerId,
          invoice == null ? null : invoice.invoiceId(), entry == null ? null : entry.id(), registerEntry,
          state.kept().subtract(onAccount), state.change(), state.cashRounding(),
          onAccount.signum() != 0 ? onAccount : null, dueDate, balanceAfter, rc.userId()), rc.requestId()));
      if (key != null) {
        idempotency.complete(uow, key, receiptNo);
      }
      return false;
    });
    return new Answer(carts.answer(rc, id, List.of()), replayed);
  }

  /**
   * An order cart completed (§33.15 steps 9d1, 9d2): a customer other than
   * the walk-in (409 ORDER_CUSTOMER_REQUIRED); what its payments kept (less
   * the cash rounding) is its deposit, at least the store's
   * minimumDepositPercent of its total, taxes in, rounded to the cent, unless
   * the cashier holds pos.customerOrder.depositOverride or the completion
   * comes with an approval (409 DEPOSIT_BELOW_MINIMUM, params minimum and
   * deposit). Its receipt number, its customer order (pos.customer-order,
   * its store's series) with the cart's amounts, then one sales order per
   * source location (each line's, else the cart's), in the order the
   * sources come, placed through SalesApi.placeOrder (reserved there), and
   * the order's lines, each with its sales order line. A deposit: a DEPOSIT
   * entry in the customer ledger, the tenders' GL entry against the POS
   * setup's deposits account (409 POS_SETUP_INCOMPLETE without one), a
   * register entry (depositTaken), the order's deposits. No invoice: nothing
   * is sold yet. Returns the receipt number.
   */
  private String completeOrder(UnitOfWork uow, RequestContext rc, Till till, StoredSession session,
      StoredCart stored, LoadCompletionOperation.Output loaded, List<StoredPayment> approved,
      TillApprovals.Approval approval) {
    TillRegister register = till.register();
    long companyId = rc.companyId();
    long id = stored.id();
    CompletingCart cart = loaded.cart();
    Tendering.State state = Tendering.of(cart.total(), CheckoutViews.approved(approved));
    BigDecimal deposit = money(state.kept().subtract(state.cashRounding()));
    BigDecimal percent = register.minimumDepositPercent();
    BigDecimal minimum = percent == null ? BigDecimal.ZERO
        : money(cart.total().multiply(percent).movePointLeft(2));
    Long depositApprover = null;
    if (deposit.compareTo(minimum) < 0 && !rc.hasPermission(DEPOSIT_OVERRIDE)) {
      if (approval == null) {
        throw (ConflictException) new ConflictException("DEPOSIT_BELOW_MINIMUM", "The deposit of "
            + deposit.toPlainString() + " is below the store's minimum of " + minimum.toPlainString()
            + ": take more, or complete with an approval").param("minimum", minimum).param("deposit", deposit);
      }
      depositApprover = approvals.approver(uow, till, companyId, approval, DEPOSIT_OVERRIDE).id();
    }
    SessionAccounts accounts = deposit.signum() > 0
        ? depositAccounts(uow, rc) : null;
    Map<Long, BigDecimal> kept = deposit.signum() > 0 ? kept(register, approved, state, accounts) : Map.of();
    if (cart.customerId() == null || cart.customerId().equals(register.walkInCustomerId())) {
      throw new ConflictException("ORDER_CUSTOMER_REQUIRED", "An order is a customer's: choose them first");
    }
    PosCustomerOrderRepository.CartOrder own = loadCartOrder.execute(uow,
        new LoadCartOrderOperation.Input(companyId, id)).orElseThrow();
    if (loaded.lines().stream().anyMatch(l -> l.kind() != LineKind.SALE)) {
      throw new ConflictException("NOT_IN_AN_ORDER", "An order holds sale lines only");
    }
    if (cart.placeOfSupply() == null) {
      throw new ConflictException("PLACE_OF_SUPPLY_REQUIRED", "The place of supply is needed to tax the order");
    }
    LocalDate date = session.businessDate();
    Instant now = clock.instant();
    String receiptNo = numbers.next(uow, NumberRequest.of(companyId, RECEIPT_TYPE)
        .param(RECEIPT_REGISTER, String.valueOf(register.id())));
    String orderNo = numbers.next(uow, NumberRequest.of(companyId, ORDER_TYPE)
        .param(ORDER_STORE, String.valueOf(own.storeId())));
    long orderId = insertOrder.execute(uow, new InsertCustomerOrderOperation.Input(
        new PosCustomerOrderRepository.NewOrder(companyId, orderNo, cart.customerId(), own.storeId(), id,
            tills.employee(rc), cart.salesStaffId(), date, own, cart.currencyId(), cart.placeOfSupply(),
            cart.taxExemptionCode(), cart.taxExemptionNumber(), cart.taxExemptionHolder(), cart.discountPercent(),
            cart.discountAmount(), cart.discountReasonCode(), cart.subtotal(), cart.lineDiscountTotal(),
            cart.orderDiscountTotal(), cart.taxTotal(), cart.total(), now, rc.userId()), rc.requestId()));

    // one sales order per source location, its lines in the cart's order
    Map<Long, List<CompletingLine>> bySource = new LinkedHashMap<>();
    for (CompletingLine l : loaded.lines()) {
      Long source = l.locationId() != null ? l.locationId() : cart.locationId();
      if (source == null) {
        throw new ConflictException("LOCATION_REQUIRED", "The cart has no location to take the goods from");
      }
      bySource.computeIfAbsent(source, k -> new ArrayList<>()).add(l);
    }
    Map<Long, long[]> carried = new LinkedHashMap<>(); // cart line -> {sales order, its line}
    for (Map.Entry<Long, List<CompletingLine>> e : bySource.entrySet()) {
      List<SalesApi.OrderLineToPlace> toPlace = e.getValue().stream()
          .map(l -> new SalesApi.OrderLineToPlace(l.productId(), l.description(), l.quantity(), l.unitOfMeasureId(),
              l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(), l.priceOverrideReasonCode(),
              l.discountPercent(), l.discountAmount(), l.discountReasonCode(), l.orderDiscountAmount(),
              l.taxCategoryCode(), l.lineAmount(), l.salesStaffId()))
          .toList();
      SalesApi.PlacedOrder placed = sales.placeOrder(uow, rc, new SalesApi.OrderToPlace(orderId, orderNo,
          cart.customerId(), cart.currencyId(), date, own.requestedDate(), cart.placeOfSupply(), e.getKey(),
          cart.salesStaffId(), cart.discountPercent(), cart.discountReasonCode(), taxExemption(cart), toPlace));
      for (int i = 0; i < e.getValue().size(); i++) {
        carried.put(e.getValue().get(i).id(), new long[] { placed.orderId(), placed.lineIds().get(i) });
      }
    }
    List<PosCustomerOrderRepository.NewLine> lines = new ArrayList<>();
    for (CompletingLine l : loaded.lines()) {
      long[] so = carried.get(l.id());
      lines.add(new PosCustomerOrderRepository.NewLine(lines.size() + 1, l.productId(), l.description(),
          l.quantity(), l.unitOfMeasureId(), l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(),
          l.priceOverrideReasonCode(), l.discountPercent(), l.discountAmount(), l.discountReasonCode(),
          l.orderDiscountAmount() == null ? BigDecimal.ZERO : l.orderDiscountAmount(), l.taxCategoryCode(),
          l.lineAmount(), l.taxAmount(), l.salesStaffId(),
          l.locationId() != null ? l.locationId() : cart.locationId(), so[0], so[1]));
    }
    insertOrderLines.execute(uow, new InsertCustomerOrderLinesOperation.Input(companyId, orderId, lines, now,
        rc.userId()));
    Long registerEntry = null;
    Long entryId = null;
    if (deposit.signum() > 0) {
      Deposited d = takeDeposit(uow, rc, register, date, id, receiptNo, cart.customerId(), orderId, orderNo,
          BigDecimal.ZERO, deposit, state, kept, accounts);
      registerEntry = d.registerEntryId();
      entryId = d.journalEntryId();
    }
    completeCart.execute(uow, new CompleteCartOperation.Input(new PosCheckoutRepository.Completion(companyId, id,
        receiptNo, date, now, tills.employee(rc), cart.customerId(), null, entryId, registerEntry, state.kept(),
        state.change(), state.cashRounding(), null, null, null, orderId, deposit.signum() > 0 ? deposit : null,
        depositApprover, rc.userId()), rc.requestId()));
    return receiptNo;
  }

  /**
   * A pickup completed (§33.15 step 9e): paid in full (409 BALANCE_DUE; on
   * account within the customer's credit, as a sale), its order locked and
   * still open (409 CUSTOMER_ORDER_NOT_OPEN), each line it holds still ready
   * (409 LINE_NOT_READY, param lineNo). Its receipt number, then each sales
   * order concerned posted for its lines (SalesApi.postOrderLines: an invoice
   * each, the order's deposits applied, the oldest first); what they come to
   * and what the deposits paid must be what the cart was quoted (409
   * PICKUP_CHANGED: take the pickup again). One GL entry: the tenders and the
   * deposits account (409 POS_SETUP_INCOMPLETE without one, when deposits
   * apply) debited, receivables credited with what they settle; each
   * invoice's payment in the customer ledger, the rest left on account; a
   * register entry of the customer order; the order's lines fulfilled, its
   * deposits applied and its status. Returns the receipt number.
   */
  private String completePickup(UnitOfWork uow, RequestContext rc, TillRegister register, StoredSession session,
      StoredCart cart) {
    long companyId = rc.companyId();
    long id = cart.id();
    List<StoredPayment> approved = payments(uow, rc, id).stream()
        .filter(p -> p.status() == PaymentStatus.APPROVED).toList();
    Tendering.State state = Tendering.of(cart.total(), CheckoutViews.approved(approved));
    if (!state.settled()) {
      throw (ConflictException) new ConflictException("BALANCE_DUE", "The cart isn't paid: "
          + state.balance().toPlainString() + " is left").param("balance", state.balance())
          .param("cashDue", state.cashDue());
    }
    PosCustomerOrderRepository.OrderToPay order = findOrderToPay.execute(uow, new FindOrderToPayOperation.Input(
        companyId, cart.pickupOrderId(), true)).orElseThrow();
    if (!order.open()) {
      throw (ConflictException) new ConflictException("CUSTOMER_ORDER_NOT_OPEN", "Customer order "
          + order.orderNo() + " is " + order.status()).param("orderNo", order.orderNo());
    }
    List<PosCustomerOrderRepository.OrderLineToFulfil> lines = loadOrderLines.execute(uow,
        LoadOrderLinesOperation.Input.ofCart(companyId, id)).stream().filter(l -> !l.fulfilled()).toList();
    if (lines.isEmpty()) {
      throw new ConflictException("PICKUP_CHANGED", "The cart holds no line to pick up: take the pickup again");
    }
    var demand = pickups.demand(uow, companyId, lines);
    for (PosCustomerOrderRepository.OrderLineToFulfil l : lines) {
      if (!PosPickupService.ready(l, demand)) {
        throw (ConflictException) new ConflictException("LINE_NOT_READY", "Line " + l.lineNo()
            + " of customer order " + order.orderNo() + " is no longer ready").param("lineNo", l.lineNo());
      }
    }
    long customerId = order.customerId();
    BigDecimal onAccount = onAccount(approved);
    BigDecimal balanceAfter = null;
    if (onAccount.signum() > 0) {
      balanceAfter = checkAccount(uow, rc, customerId, onAccount, approved).add(onAccount);
    }
    LocalDate date = session.businessDate();
    String receiptNo = numbers.next(uow, NumberRequest.of(companyId, RECEIPT_TYPE)
        .param(RECEIPT_REGISTER, String.valueOf(register.id())));

    // each sales order's lines posted: an invoice each, the order's deposits applied
    List<RecordFulfilmentOperation.Invoiced> invoiced = new ArrayList<>();
    List<SalesApi.PostedOrderLines> posted = new ArrayList<>();
    BigDecimal total = BigDecimal.ZERO;
    BigDecimal applied = BigDecimal.ZERO;
    for (Map.Entry<Long, List<Long>> e : PosPickupService.bySalesOrder(lines).entrySet()) {
      SalesApi.PostedOrderLines p = sales.postOrderLines(uow, rc, e.getKey(), e.getValue(), date);
      posted.add(p);
      invoiced.add(new RecordFulfilmentOperation.Invoiced(p.sale().invoiceId(), p.sale().invoiceNo(),
          e.getValue()));
      total = total.add(p.sale().amounts().total());
      applied = applied.add(p.depositApplied());
    }
    if (total.compareTo(cart.pickupTotal()) != 0 || applied.compareTo(cart.depositApplied()) != 0) {
      throw (ConflictException) new ConflictException("PICKUP_CHANGED", "The invoices come to "
          + total.toPlainString() + " with " + applied.toPlainString() + " of deposits, not the cart's "
          + cart.pickupTotal().toPlainString() + " with " + cart.depositApplied().toPlainString()
          + ": take the pickup again").param("invoiceTotal", total).param("cartTotal", cart.pickupTotal());
    }

    // one entry: the tenders and the deposits applied, against what the invoices leave owing
    SessionAccounts accounts = applied.signum() > 0 ? depositAccounts(uow, rc)
        : loadAccounts.execute(uow, new LoadSessionAccountsOperation.Input(companyId));
    Map<Long, BigDecimal> debits = new LinkedHashMap<>(kept(register, approved, state, accounts));
    if (applied.signum() > 0) {
      debits.merge(accounts.depositsAccountId(), applied, BigDecimal::add);
    }
    Map<Long, BigDecimal> receivables = new LinkedHashMap<>();
    posted.forEach(p -> receivables.merge(p.sale().receivablesAccountId(), p.sale().amounts().total(),
        BigDecimal::add));
    if (onAccount.signum() > 0) { // what stays on the account moves no money
      receivables.merge(posted.get(0).sale().receivablesAccountId(), onAccount.negate(), BigDecimal::add);
    }
    JournalEntryRef entry = postTenders(uow, rc, register, CheckoutJournal.tenders(date, id, receiptNo,
        "customer order " + order.orderNo() + " (" + String.join(", ", posted.stream()
            .map(p -> "invoice " + p.sale().invoiceNo()).toList()) + ")", debits, state.cashRounding(),
        accounts.roundingAccountId(), receivables));

    // each invoice paid in the customer ledger, after its deposits, as far as the money goes
    BigDecimal left = total.subtract(applied).subtract(onAccount.max(BigDecimal.ZERO));
    List<SalesApi.RegisterLink> links = new ArrayList<>();
    List<SalesApi.RegisterLink> ledgerLinks = new ArrayList<>();
    BigDecimal gross = BigDecimal.ZERO, discount = BigDecimal.ZERO, net = BigDecimal.ZERO, tax = BigDecimal.ZERO;
    for (SalesApi.PostedOrderLines p : posted) {
      PostedSale d = p.sale();
      links.add(new SalesApi.RegisterLink(RegisterLinkKind.INVOICE, d.invoiceId(), d.invoiceNo()));
      links.add(new SalesApi.RegisterLink(RegisterLinkKind.GL_ENTRY, d.journalEntryId(), d.journalEntryNo()));
      ledgerLinks.add(new SalesApi.RegisterLink(RegisterLinkKind.CUSTOMER_LEDGER_ENTRY, d.ledgerEntryId(),
          d.invoiceNo()));
      BigDecimal pay = left.min(d.amounts().total().subtract(p.depositApplied()));
      if (pay.signum() > 0) {
        long moneyEntry = sales.recordPayment(uow, rc, new SalesApi.LedgerPayment(customerId, date,
            RegisterSourceType.POS_TRANSACTION, id, receiptNo, pay, d.ledgerEntryId()));
        ledgerLinks.add(new SalesApi.RegisterLink(RegisterLinkKind.CUSTOMER_LEDGER_ENTRY, moneyEntry, receiptNo));
        left = left.subtract(pay);
      }
      gross = gross.add(d.amounts().gross());
      discount = discount.add(d.amounts().discount());
      net = net.add(d.amounts().net());
      tax = tax.add(d.amounts().tax());
    }
    if (entry != null) {
      links.add(new SalesApi.RegisterLink(RegisterLinkKind.GL_ENTRY, entry.id(), entry.entryNo()));
    }
    links.addAll(ledgerLinks);
    BigDecimal paid = state.kept().subtract(onAccount);
    long registerEntry = sales.register(uow, rc, new SalesApi.RegisterEntry(date, RegisterSourceType.POS_TRANSACTION,
        id, receiptNo, customerId, order.id(), order.orderNo(), register.storeSiteId(), rc.userId(),
        new SalesApi.RegisterAmounts(gross, discount, net, tax, total, BigDecimal.ZERO, applied, paid,
            state.change(), state.cashRounding(), onAccount), links));

    Instant now = clock.instant();
    recordFulfilment.execute(uow, new RecordFulfilmentOperation.Input(companyId, order.id(), order.status(),
        order.depositApplied(), invoiced, date, applied, id, receiptNo, now, rc.userId(), rc.requestId()));
    findOrderToPay.execute(uow, new FindOrderToPayOperation.Input(companyId, order.id(), true)).ifPresent(o ->
        completeOrder.execute(uow, new CompleteCustomerOrderOperation.Input(companyId, o, now, rc.userId(),
            rc.requestId())));
    LocalDate dueDate = onAccount.signum() > 0 ? sales.dueDate(uow, companyId, customerId, date) : null;
    completeCart.execute(uow, new CompleteCartOperation.Input(new PosCheckoutRepository.Completion(companyId, id,
        receiptNo, date, now, tills.employee(rc), customerId, null, entry == null ? null : entry.id(),
        registerEntry, paid, state.change(), state.cashRounding(), onAccount.signum() != 0 ? onAccount : null,
        dueDate, balanceAfter, order.id(), null, null, rc.userId()), rc.requestId()));
    return receiptNo;
  }

  /**
   * A change of a customer order completed (§33.15 steps 9f1, 9f2). The
   * order locked and checked again (409 CUSTOMER_ORDER_NOT_OPEN; lines added
   * only while it is open; ORDER_CHANGED when the lines held are no longer
   * open, or its open lines or deposits no longer what the cart was made
   * with: take the change again; REASON_REQUIRED for lines cancelled without
   * a reason; NOTHING_TO_CHANGE). What is due: the open lines left, plus the
   * cart's lines, less the deposits held. Below zero, the excess goes back:
   * refunded (409 BALANCE_DUE until it all is) or transferred. Above zero,
   * what was paid is a deposit, optional; when the change raises the order's
   * total, its deposits must still reach the store's minimum of the new
   * total (409 DEPOSIT_BELOW_MINIMUM, params minimum (to take now) and
   * deposit) unless pos.customerOrder.depositOverride or an approval. Lines
   * cancelled, or deposits given back, need pos.customerOrder.cancel or an
   * approval; one approver for both (403 PERMISSION_DENIED, 422
   * INVALID_APPROVAL).
   *
   * <p>
   * Then its receipt numbered; the cart's lines added, by source location,
   * to the open sales order of the order at that source (SalesApi
   * .addOrderLines, reserved there), else a new one (placeOrder); the held
   * lines' sales order lines cancelled (those replaced without a reason);
   * the cart's lines added to the order after its last (each replaced line
   * pointing to its replacement), its totals raised; the excess given back
   * as in step 9f1 (a DEPOSIT_RETURN, then tenders and a GL entry, or a
   * DEPOSIT on the other order); a deposit taken as an order's cart takes
   * one; the held lines cancelled, the order's amounts and status. An order
   * done moves to the posted orders. Returns the receipt number.
   */
  private String completeChange(UnitOfWork uow, RequestContext rc, Till till, StoredSession session,
      StoredCart stored, TillApprovals.Approval approval) {
    TillRegister register = till.register();
    long companyId = rc.companyId();
    long id = stored.id();
    List<StoredPayment> approved = payments(uow, rc, id).stream()
        .filter(p -> p.status() == PaymentStatus.APPROVED).toList();
    LoadCompletionOperation.Output loaded = loadCompletion.execute(uow, new LoadCompletionOperation.Input(
        companyId, id)).orElseThrow();
    CompletingCart cart = loaded.cart();
    List<CompletingLine> added = loaded.lines();
    Tendering.State state = Tendering.of(cart.total(), CheckoutViews.approved(approved));
    PosCustomerOrderRepository.ChangeAmounts change = loadChange.execute(uow, new LoadChangeOperation.Input(
        companyId, id)).orElseThrow().change();
    PosCustomerOrderRepository.OrderToPay order = findOrderToPay.execute(uow, new FindOrderToPayOperation.Input(
        companyId, change.orderId(), true))
        .orElseThrow(() -> new ConflictException("CUSTOMER_ORDER_NOT_OPEN", "The customer order is done"));
    if (!PosOrderChangeService.changeable(order) || !added.isEmpty() && !order.open()) {
      throw (ConflictException) new ConflictException("CUSTOMER_ORDER_NOT_OPEN", "Customer order "
          + order.orderNo() + " is " + order.status()).param("orderNo", order.orderNo());
    }
    if (added.stream().anyMatch(l -> l.kind() != LineKind.SALE)) {
      throw new ConflictException("NOT_IN_AN_ORDER", "An order holds sale lines only");
    }
    List<PosCustomerOrderRepository.OrderLineToFulfil> held = loadOrderLines.execute(uow,
        LoadOrderLinesOperation.Input.ofChange(companyId, id));
    List<PosCustomerOrderRepository.OrderLineToFulfil> all = loadOrderLines.execute(uow,
        LoadOrderLinesOperation.Input.ofOrder(companyId, order.id()));
    Set<Long> heldIds = new HashSet<>();
    held.forEach(l -> heldIds.add(l.id()));
    Set<Long> replacedIds = new HashSet<>();
    added.stream().map(CompletingLine::replacesOrderLineId).filter(Objects::nonNull).forEach(replacedIds::add);
    PosOrderChangeService.Plan plan = PosOrderChangeService.plan(order, all, held);
    BigDecimal depositsHeld = money(order.depositsHeld());
    if (held.stream().anyMatch(l -> !l.open()) || !heldIds.containsAll(replacedIds)
        || !same(plan.cancelled(), change.cancelledTotal()) || !same(plan.openLeft(), change.openTotal())
        || !same(depositsHeld, change.depositsHeld())) {
      throw (ConflictException) new ConflictException("ORDER_CHANGED", "Customer order " + order.orderNo()
          + " changed since the cart was made: take the change again").param("orderNo", order.orderNo());
    }
    List<PosCustomerOrderRepository.OrderLineToFulfil> plain = held.stream()
        .filter(l -> !replacedIds.contains(l.id())).toList();
    if (!plain.isEmpty() && change.reasonCode() == null) {
      throw new ConflictException("REASON_REQUIRED", "Lines cancelled need a reason: take the change again with "
          + "one");
    }
    BigDecimal addedTotal = money(cart.subtotal().add(cart.taxTotal()));
    BigDecimal due = money(plan.openLeft().add(addedTotal).subtract(depositsHeld));
    BigDecimal excess = due.signum() < 0 ? due.negate() : BigDecimal.ZERO;
    if (held.isEmpty() && added.isEmpty() && excess.signum() == 0) {
      throw (ConflictException) new ConflictException("NOTHING_TO_CHANGE", "Customer order " + order.orderNo()
          + " has no line cancelled or added, and its deposits hold nothing to give back")
          .param("orderNo", order.orderNo());
    }
    boolean transfer = change.transferOrderId() != null;
    if (!transfer && !state.settled() && excess.signum() > 0) {
      throw (ConflictException) new ConflictException("BALANCE_DUE", "The refund isn't all given back: "
          + state.balance().negate().toPlainString() + " is left").param("balance", state.balance())
          .param("cashDue", state.cashDue());
    }
    BigDecimal deposit = due.signum() > 0 ? money(state.kept().subtract(state.cashRounding())) : BigDecimal.ZERO;

    // the store's minimum, when the change raises what the order comes to
    BigDecimal netBefore = order.total().subtract(order.cancelledTotal());
    BigDecimal netAfter = netBefore.subtract(plan.cancelled()).add(addedTotal);
    boolean override = false;
    BigDecimal percent = register.minimumDepositPercent();
    if (percent != null && netAfter.compareTo(netBefore) > 0 && due.signum() > 0) {
      BigDecimal minimum = money(netAfter.multiply(percent).movePointLeft(2));
      BigDecimal before = order.depositTotal().subtract(order.depositRefunded());
      if (before.add(deposit).compareTo(minimum) < 0 && !rc.hasPermission(DEPOSIT_OVERRIDE)) {
        if (approval == null) {
          BigDecimal needed = money(minimum.subtract(before).max(BigDecimal.ZERO));
          throw (ConflictException) new ConflictException("DEPOSIT_BELOW_MINIMUM", "The deposit of "
              + deposit.toPlainString() + " leaves the order's deposits below the store's minimum: take "
              + needed.toPlainString() + ", or complete with an approval").param("minimum", needed)
              .param("deposit", deposit);
        }
        override = true;
      }
    }
    boolean cancelling = !plain.isEmpty() || excess.signum() > 0;
    List<String> needed = new ArrayList<>();
    if (cancelling) {
      needed.add(PosOrderChangeService.CANCEL);
    }
    if (override) {
      needed.add(DEPOSIT_OVERRIDE);
    }
    Long approver = approvals.requireOrApproveAll(uow, rc, till, needed, approval);
    Long cancelApprover = cancelling && !rc.hasPermission(PosOrderChangeService.CANCEL) ? approver : null;
    Long depositApprover = override ? approver : null;
    PosCustomerOrderRepository.OrderToPay target = transfer
        ? changes.transferTarget(uow, companyId, order, change.transferOrderId(), excess) : null;
    SessionAccounts accounts = deposit.signum() > 0 || excess.signum() > 0 && !transfer
        ? depositAccounts(uow, rc) : null;
    LocalDate date = session.businessDate();
    Instant now = clock.instant();
    String receiptNo = numbers.next(uow, NumberRequest.of(companyId, RECEIPT_TYPE)
        .param(RECEIPT_REGISTER, String.valueOf(register.id())));

    // the cart's lines to the sales orders, by source: the order's open one there, else a new one
    Map<Long, List<CompletingLine>> bySource = new LinkedHashMap<>();
    for (CompletingLine l : added) {
      Long source = l.locationId() != null ? l.locationId() : cart.locationId();
      if (source == null) {
        throw new ConflictException("LOCATION_REQUIRED", "The cart has no location to take the goods from");
      }
      bySource.computeIfAbsent(source, k -> new ArrayList<>()).add(l);
    }
    Map<Long, long[]> carried = new LinkedHashMap<>(); // cart line -> {sales order, its line}
    for (Map.Entry<Long, List<CompletingLine>> e : bySource.entrySet()) {
      List<SalesApi.OrderLineToPlace> toPlace = e.getValue().stream()
          .map(l -> new SalesApi.OrderLineToPlace(l.productId(), l.description(), l.quantity(), l.unitOfMeasureId(),
              l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(), l.priceOverrideReasonCode(),
              l.discountPercent(), l.discountAmount(), l.discountReasonCode(), l.orderDiscountAmount(),
              l.taxCategoryCode(), l.lineAmount(), l.salesStaffId()))
          .toList();
      Long salesOrderId = all.stream().filter(l -> l.open() && l.sourceLocationId() == e.getKey())
          .map(PosCustomerOrderRepository.OrderLineToFulfil::salesOrderId).findFirst().orElse(null);
      List<Long> lineIds;
      if (salesOrderId != null) {
        lineIds = sales.addOrderLines(uow, rc, salesOrderId, toPlace, date);
      } else {
        SalesApi.PlacedOrder placed = sales.placeOrder(uow, rc, new SalesApi.OrderToPlace(order.id(),
            order.orderNo(), order.customerId(), cart.currencyId(), date, order.requestedDate(),
            cart.placeOfSupply(), e.getKey(), cart.salesStaffId(), null, null, taxExemption(cart), toPlace));
        salesOrderId = placed.orderId();
        lineIds = placed.lineIds();
      }
      for (int i = 0; i < e.getValue().size(); i++) {
        carried.put(e.getValue().get(i).id(), new long[] { salesOrderId, lineIds.get(i) });
      }
    }
    // the held lines' sales order lines cancelled: for the reason, those replaced without one
    List<PosCustomerOrderRepository.OrderLineToFulfil> replaced = held.stream()
        .filter(l -> replacedIds.contains(l.id())).toList();
    for (Map.Entry<Long, List<Long>> e : PosOrderChangeService.bySalesOrder(plain).entrySet()) {
      sales.cancelOrderLines(uow, rc, e.getKey(), e.getValue(), change.reasonCode());
    }
    for (Map.Entry<Long, List<Long>> e : PosOrderChangeService.bySalesOrder(replaced).entrySet()) {
      sales.cancelOrderLines(uow, rc, e.getKey(), e.getValue(), null);
    }
    // the cart's lines to the customer order, after its last
    if (!added.isEmpty()) {
      long lineNo = all.stream().mapToLong(PosCustomerOrderRepository.OrderLineToFulfil::lineNo).max().orElse(0);
      List<PosCustomerOrderRepository.NewLine> lines = new ArrayList<>();
      Map<Integer, Long> replaces = new HashMap<>();
      BigDecimal shares = BigDecimal.ZERO;
      for (CompletingLine l : added) {
        long[] so = carried.get(l.id());
        BigDecimal share = l.orderDiscountAmount() == null ? BigDecimal.ZERO : l.orderDiscountAmount();
        shares = shares.add(share);
        if (l.replacesOrderLineId() != null) {
          replaces.put(lines.size(), l.replacesOrderLineId());
        }
        lines.add(new PosCustomerOrderRepository.NewLine(++lineNo, l.productId(), l.description(), l.quantity(),
            l.unitOfMeasureId(), l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(),
            l.priceOverrideReasonCode(), l.discountPercent(), l.discountAmount(), l.discountReasonCode(), share,
            l.taxCategoryCode(), l.lineAmount(), l.taxAmount(), l.salesStaffId(),
            l.locationId() != null ? l.locationId() : cart.locationId(), so[0], so[1]));
      }
      addOrderLines.execute(uow, new AddCustomerOrderLinesOperation.Input(companyId, order.id(), id, lines,
          replaces, new PosCustomerOrderRepository.AddedTotals(cart.subtotal(), cart.lineDiscountTotal(), shares,
              zeroIfNull(cart.gstAmount()), zeroIfNull(cart.hstAmount()), zeroIfNull(cart.qstAmount()),
              zeroIfNull(cart.pstAmount()), cart.taxTotal(), addedTotal),
          receiptNo, now, rc.userId(), rc.requestId()));
    }
    // what the deposits give back: refunded in tenders, or transferred; or a deposit taken
    Long journalEntryId = null;
    Long registerEntryId = null;
    if (excess.signum() > 0) {
      long returned = sales.recordDepositReturn(uow, rc, new SalesApi.Deposit(order.customerId(), date,
          RegisterSourceType.POS_TRANSACTION, id, receiptNo, excess, order.id()));
      if (target != null) {
        sales.recordDeposit(uow, rc, new SalesApi.Deposit(order.customerId(), date,
            RegisterSourceType.POS_TRANSACTION, id, receiptNo, excess, target.id()));
        addDeposit.execute(uow, new AddDepositOperation.Input(companyId, target.id(), target.depositTotal(),
            excess, receiptNo, now, rc.userId(), rc.requestId()));
      } else {
        JournalEntryRef entry = postTenders(uow, rc, register, CheckoutJournal.tenders(date, id, receiptNo,
            "the deposits of customer order " + order.orderNo(), kept(register, approved, state, accounts),
            state.cashRounding(), accounts.roundingAccountId(), Map.of(accounts.depositsAccountId(),
                excess.negate())));
        List<SalesApi.RegisterLink> links = new ArrayList<>();
        if (entry != null) {
          journalEntryId = entry.id();
          links.add(new SalesApi.RegisterLink(RegisterLinkKind.GL_ENTRY, entry.id(), entry.entryNo()));
        }
        links.add(new SalesApi.RegisterLink(RegisterLinkKind.CUSTOMER_LEDGER_ENTRY, returned, receiptNo));
        BigDecimal zero = BigDecimal.ZERO;
        registerEntryId = sales.register(uow, rc, new SalesApi.RegisterEntry(date,
            RegisterSourceType.POS_TRANSACTION, id, receiptNo, order.customerId(), order.id(), order.orderNo(),
            register.storeSiteId(), rc.userId(), new SalesApi.RegisterAmounts(zero, zero, zero, zero, zero,
                excess.negate(), zero, state.kept(), state.change(), state.cashRounding(), zero), links));
      }
    } else if (deposit.signum() > 0) {
      Deposited d = takeDeposit(uow, rc, register, date, id, receiptNo, order.customerId(), order.id(),
          order.orderNo(), order.depositTotal(), deposit, state, kept(register, approved, state, accounts), accounts);
      journalEntryId = d.journalEntryId();
      registerEntryId = d.registerEntryId();
    }
    if (!held.isEmpty() || excess.signum() > 0) {
      recordCancellation.execute(uow, new RecordCancellationOperation.Input(companyId, order.id(), order.status(),
          held.stream().map(PosCustomerOrderRepository.OrderLineToFulfil::id).toList(),
          replaced.stream().map(PosCustomerOrderRepository.OrderLineToFulfil::id).toList(),
          held.stream().map(PosCustomerOrderRepository.OrderLineToFulfil::lineNo).toList(),
          plain.isEmpty() ? null : change.reasonCode(), plan.cancelled(), excess,
          target == null ? null : target.orderNo(), date, id, receiptNo, cancelApprover, now, rc.userId(),
          rc.requestId()));
    }
    findOrderToPay.execute(uow, new FindOrderToPayOperation.Input(companyId, order.id(), true)).ifPresent(o ->
        completeOrder.execute(uow, new CompleteCustomerOrderOperation.Input(companyId, o, now, rc.userId(),
            rc.requestId())));
    completeCart.execute(uow, new CompleteCartOperation.Input(new PosCheckoutRepository.Completion(companyId, id,
        receiptNo, date, now, tills.employee(rc), order.customerId(), null, journalEntryId, registerEntryId,
        state.kept(), state.change(), state.cashRounding(), null, null, null, order.id(),
        deposit.signum() > 0 ? deposit : null, depositApprover, rc.userId()), rc.requestId()));
    return receiptNo;
  }

  /** Two amounts the same to the cent; null is zero. */
  private static boolean same(BigDecimal a, BigDecimal b) {
    return money(zeroIfNull(a)).compareTo(money(zeroIfNull(b))) == 0;
  }

  private static BigDecimal zeroIfNull(BigDecimal d) {
    return d == null ? BigDecimal.ZERO : d;
  }

  /** What taking a deposit wrote: the tenders' GL entry (null when nothing moved) and the register entry. */
  private record Deposited(Long journalEntryId, long registerEntryId) {
  }

  /**
   * A deposit taken on a customer order (§33.15 step 9d2): its DEPOSIT entry
   * in the customer ledger, the tenders' GL entry against the deposits
   * account, a register entry (depositTaken, what was paid, the change and
   * the rounding; no sale), the order's deposits raised. The caller holds
   * the order (a new one, or locked).
   */
  private Deposited takeDeposit(UnitOfWork uow, RequestContext rc, TillRegister register, LocalDate date, long id,
      String receiptNo, long customerId, long orderId, String orderNo, BigDecimal before, BigDecimal deposit,
      Tendering.State state, Map<Long, BigDecimal> kept, SessionAccounts accounts) {
    long ledgerEntry = sales.recordDeposit(uow, rc, new SalesApi.Deposit(customerId, date,
        RegisterSourceType.POS_TRANSACTION, id, receiptNo, deposit, orderId));
    JournalEntryRef entry = postTenders(uow, rc, register, CheckoutJournal.tenders(date, id, receiptNo,
        "a deposit on customer order " + orderNo, kept, state.cashRounding(), accounts.roundingAccountId(),
        Map.of(accounts.depositsAccountId(), deposit)));
    List<SalesApi.RegisterLink> links = new ArrayList<>();
    if (entry != null) {
      links.add(new SalesApi.RegisterLink(RegisterLinkKind.GL_ENTRY, entry.id(), entry.entryNo()));
    }
    links.add(new SalesApi.RegisterLink(RegisterLinkKind.CUSTOMER_LEDGER_ENTRY, ledgerEntry, receiptNo));
    BigDecimal zero = BigDecimal.ZERO;
    long registerEntry = sales.register(uow, rc, new SalesApi.RegisterEntry(date,
        RegisterSourceType.POS_TRANSACTION, id, receiptNo, customerId, orderId, orderNo, register.storeSiteId(),
        rc.userId(), new SalesApi.RegisterAmounts(zero, zero, zero, zero, zero, deposit, zero, state.kept(),
            state.change(), state.cashRounding(), zero), links));
    addDeposit.execute(uow, new AddDepositOperation.Input(rc.companyId(), orderId, before, deposit, receiptNo,
        clock.instant(), rc.userId(), rc.requestId()));
    return new Deposited(entry == null ? null : entry.id(), registerEntry);
  }

  /** The POS setup's accounts, the deposits account required (409 POS_SETUP_INCOMPLETE, param missing). */
  private SessionAccounts depositAccounts(UnitOfWork uow, RequestContext rc) {
    SessionAccounts accounts = loadAccounts.execute(uow, new LoadSessionAccountsOperation.Input(rc.companyId()));
    if (accounts.depositsAccountId() == null) {
      throw (ConflictException) new ConflictException("POS_SETUP_INCOMPLETE",
          "The POS setup lacks the account deposits post to: depositsAccountId")
          .param("missing", List.of(PosSetup.DEPOSITS_ACCOUNT_ID.name()));
    }
    return accounts;
  }

  /**
   * A cart paying on a customer order completed (§33.15 step 9d2): paid in
   * full (409 BALANCE_DUE), the order locked and checked again (409
   * CUSTOMER_ORDER_NOT_OPEN, ORDER_OTHER_CUSTOMER, DEPOSIT_EXCEEDS_BALANCE with param
   * balance), its receipt numbered, then the deposit taken as an order's
   * cart takes one (takeDeposit). Returns the receipt number.
   */
  private String completeOrderPayment(UnitOfWork uow, RequestContext rc, TillRegister register,
      StoredSession session, StoredCart cart) {
    long id = cart.id();
    List<StoredPayment> approved = payments(uow, rc, id).stream()
        .filter(p -> p.status() == PaymentStatus.APPROVED).toList();
    Tendering.State state = Tendering.of(cart.total(), CheckoutViews.approved(approved));
    if (!state.settled()) {
      throw (ConflictException) new ConflictException("BALANCE_DUE", "The cart isn't paid: "
          + state.balance().toPlainString() + " is left").param("balance", state.balance())
          .param("cashDue", state.cashDue());
    }
    PosCustomerOrderRepository.OrderToPay order = findOrderToPay.execute(uow, new FindOrderToPayOperation.Input(
        rc.companyId(), cart.depositOrderId(), true))
        .orElseThrow(() -> new ConflictException("CUSTOMER_ORDER_NOT_OPEN", "The customer order is gone"));
    BigDecimal deposit = cart.orderPayment();
    if (!order.open()) {
      throw (ConflictException) new ConflictException("CUSTOMER_ORDER_NOT_OPEN", "Customer order " + order.orderNo()
          + " takes no more deposits").param("orderNo", order.orderNo());
    }
    if (cart.customerId() == null || cart.customerId() != order.customerId()) {
      throw (ConflictException) new ConflictException("ORDER_OTHER_CUSTOMER", "Customer order "
          + order.orderNo() + " is another customer's").param("orderNo", order.orderNo());
    }
    if (deposit.compareTo(order.balance()) > 0) {
      throw (ConflictException) new ConflictException("DEPOSIT_EXCEEDS_BALANCE", "Only "
          + order.balance().toPlainString() + " is left to pay on customer order " + order.orderNo())
          .param("balance", order.balance()).param("orderNo", order.orderNo());
    }
    SessionAccounts accounts = depositAccounts(uow, rc);
    Map<Long, BigDecimal> kept = kept(register, approved, state, accounts);
    LocalDate date = session.businessDate();
    String receiptNo = numbers.next(uow, NumberRequest.of(rc.companyId(), RECEIPT_TYPE)
        .param(RECEIPT_REGISTER, String.valueOf(register.id())));
    Deposited d = takeDeposit(uow, rc, register, date, id, receiptNo, order.customerId(), order.id(),
        order.orderNo(), order.depositTotal(), deposit, state, kept, accounts);
    completeCart.execute(uow, new CompleteCartOperation.Input(new PosCheckoutRepository.Completion(
        rc.companyId(), id, receiptNo, date, clock.instant(), tills.employee(rc), order.customerId(), null,
        d.journalEntryId(), d.registerEntryId(), state.kept(), state.change(), state.cashRounding(), null, null,
        null, order.id(), deposit, null, rc.userId()), rc.requestId()));
    return receiptNo;
  }

  /**
   * A payment on account completed (§33.15 step 7d): its receipt numbered, a
   * PAYMENT in the customer ledger applied to their oldest open entries
   * (SalesApi.payOnAccount; what is left stays open as a credit), the
   * tenders' entry against receivables, and a register entry with no sale
   * (paid the money kept, onAccount the payment below zero). The customer
   * is locked; the cart keeps their balance after, for its receipt. 409
   * BALANCE_DUE, CUSTOMER_REQUIRED (no customer, or the walk-in), and the
   * setups' POS_SETUP_INCOMPLETE and SALES_SETUP_INCOMPLETE. Returns the
   * receipt number.
   */
  private String completeAccountPayment(UnitOfWork uow, RequestContext rc, TillRegister register,
      StoredSession session, StoredCart cart) {
    long id = cart.id();
    List<StoredPayment> approved = payments(uow, rc, id).stream()
        .filter(p -> p.status() == PaymentStatus.APPROVED).toList();
    Tendering.State state = Tendering.of(cart.total(), CheckoutViews.approved(approved));
    if (!state.settled()) {
      throw (ConflictException) new ConflictException("BALANCE_DUE", "The cart isn't paid: "
          + state.balance().toPlainString() + " is left").param("balance", state.balance())
          .param("cashDue", state.cashDue());
    }
    Long customerId = cart.customerId();
    if (customerId == null || customerId == register.walkInCustomerId()) {
      throw new ConflictException("CUSTOMER_REQUIRED", "A payment on account is a customer's: choose them");
    }
    SessionAccounts accounts = loadAccounts.execute(uow, new LoadSessionAccountsOperation.Input(rc.companyId()));
    Map<Long, BigDecimal> kept = kept(register, approved, state, accounts);
    BigDecimal amount = cart.accountPayment();
    // the customer locked, their balance before it
    BigDecimal before = sales.creditCheck(uow, rc.companyId(), customerId, BigDecimal.ZERO)
        .orElseThrow(() -> new ConflictException("CUSTOMER_REQUIRED",
            "The cart's customer is gone: void the payments and the cart"))
        .balance();

    LocalDate date = session.businessDate();
    String receiptNo = numbers.next(uow, NumberRequest.of(rc.companyId(), RECEIPT_TYPE)
        .param(RECEIPT_REGISTER, String.valueOf(register.id())));
    SalesApi.AccountPayment paid = sales.payOnAccount(uow, rc, new SalesApi.LedgerPayment(customerId, date,
        RegisterSourceType.POS_TRANSACTION, id, receiptNo, amount, null));
    JournalEntryRef entry = postTenders(uow, rc, register, CheckoutJournal.tenders(date, id, receiptNo,
        "the account of customer " + customerNo(uow, rc, customerId), kept, state.cashRounding(),
        accounts.roundingAccountId(), Map.of(paid.receivablesAccountId(), amount)));
    List<SalesApi.RegisterLink> links = new ArrayList<>();
    if (entry != null) {
      links.add(new SalesApi.RegisterLink(RegisterLinkKind.GL_ENTRY, entry.id(), entry.entryNo()));
    }
    links.add(new SalesApi.RegisterLink(RegisterLinkKind.CUSTOMER_LEDGER_ENTRY, paid.ledgerEntryId(), receiptNo));
    BigDecimal zero = BigDecimal.ZERO;
    long registerEntry = sales.register(uow, rc, new SalesApi.RegisterEntry(date,
        RegisterSourceType.POS_TRANSACTION, id, receiptNo, customerId, null, null, register.storeSiteId(),
        rc.userId(), new SalesApi.RegisterAmounts(zero, zero, zero, zero, zero, zero, zero, state.kept(),
            state.change(), state.cashRounding(), amount.negate()), links));
    completeCart.execute(uow, new CompleteCartOperation.Input(new PosCheckoutRepository.Completion(
        rc.companyId(), id, receiptNo, date, clock.instant(), tills.employee(rc), customerId, null,
        entry == null ? null : entry.id(), registerEntry, state.kept(), state.change(), state.cashRounding(),
        null, null, before.subtract(amount), rc.userId()), rc.requestId()));
    return receiptNo;
  }

  /**
   * What the store kept, by account: each tender's on its account (cash on
   * the till, less the change). 409 POS_SETUP_INCOMPLETE (param missing)
   * when an account is missing, the rounding account included when cash was
   * rounded.
   */
  private static Map<Long, BigDecimal> kept(TillRegister register, List<StoredPayment> approved,
      Tendering.State state, SessionAccounts accounts) {
    Map<Long, BigDecimal> kept = new LinkedHashMap<>();
    Set<String> missing = new LinkedHashSet<>();
    for (StoredPayment p : approved) {
      if (p.kind() == TenderKind.ON_ACCOUNT) {
        continue; // no money: the invoice's receivable stays open
      }
      boolean cash = p.kind() == TenderKind.CASH;
      Long account = cash ? register.cashAccountId() : p.glAccountId();
      if (account == null) {
        missing.add(cash ? "cashAccountId" : "tenderTypes." + p.tenderCode() + ".glAccountId");
      } else {
        kept.merge(account, p.amount(), BigDecimal::add);
      }
    }
    if (state.change().signum() != 0 && register.cashAccountId() != null) {
      kept.merge(register.cashAccountId(), state.change().negate(), BigDecimal::add);
    }
    if (state.cashRounding().signum() != 0 && accounts.roundingAccountId() == null) {
      missing.add("roundingAccountId");
    }
    if (!missing.isEmpty()) {
      throw (ConflictException) new ConflictException("POS_SETUP_INCOMPLETE",
          "The POS setup, the register or a tender type lacks the accounts this sale posts to: "
              + String.join(", ", missing)).param("missing", List.copyOf(missing));
    }
    return kept;
  }

  /**
   * A sale on account checked again at completion (§33.15 step 7c1), the
   * customer locked until the transaction ends: their balance before it.
   * 409 NO_CREDIT_ACCOUNT (param customerNo) or CREDIT_LIMIT_EXCEEDED
   * (params customerNo, limit, balance, amount, available) when it no longer
   * passes, unless one of the ON_ACCOUNT payments was approved or the
   * cashier holds pos.account.overLimit.
   */
  private BigDecimal checkAccount(UnitOfWork uow, RequestContext rc, long customerId, BigDecimal onAccount,
      List<StoredPayment> approved) {
    SalesApi.CreditStanding standing = sales.creditCheck(uow, rc.companyId(), customerId, onAccount)
        .orElseThrow(() -> new ConflictException("CUSTOMER_REQUIRED",
            "The cart's customer is gone: void the payment on account"));
    boolean approvedBefore = approved.stream().anyMatch(p -> p.kind() == TenderKind.ON_ACCOUNT
        && p.approvedByEmployeeId() != null);
    if (standing.ok() || approvedBefore || rc.hasPermission(ACCOUNT_OVER_LIMIT)) {
      return standing.balance();
    }
    String customerNo = customerNo(uow, rc, customerId);
    if (standing.outcome() == SalesApi.CreditOutcome.NO_ACCOUNT) {
      throw (ConflictException) new ConflictException("NO_CREDIT_ACCOUNT", "Customer " + customerNo
          + " has no credit limit: void the payment on account, or take it again with an approval")
          .param("customerNo", customerNo);
    }
    throw (ConflictException) new ConflictException("CREDIT_LIMIT_EXCEEDED", money(onAccount).toPlainString()
        + " on account takes customer " + customerNo + "'s balance of " + money(standing.balance()).toPlainString()
        + " over their credit limit of " + money(standing.limit()).toPlainString()
        + ": void the payment on account, or take it again with an approval").param("customerNo", customerNo)
        .param("limit", money(standing.limit())).param("balance", money(standing.balance()))
        .param("amount", money(onAccount)).param("available", money(standing.available()));
  }

  /**
   * The credit notes of a cart of returns, posted: one per original invoice
   * and location its lines go back to (a line's own, else the cart's), its
   * lines in the cart's order, each to the sales staff of the line it brings
   * back. A price adjustment goes on its invoice's credit note for the
   * cart's location as a PRICE credit of what the cart priced (no stock),
   * after the returns: within a credit note the returns come first, and the
   * credit notes with an adjustment are posted after the invoice's others,
   * so it is priced from what the returns left, as the cart was. Each cart
   * line's credit note line goes to {@code postedLines}.
   */
  private List<PostedSale> credits(UnitOfWork uow, RequestContext rc, CompletingCart cart,
      List<CompletingLine> lines, LocalDate date, String receiptNo, Map<Long, Long> postedLines) {
    Map<Long, OriginalLine> originals = loadOriginals.execute(uow, new LoadReturnOriginalsOperation.Input(
        rc.companyId(), lines.stream().map(CompletingLine::returnOfLineId).distinct().toList()));
    record Group(long invoiceId, Long locationId) {
    }
    Map<Group, List<CompletingLine>> groups = new LinkedHashMap<>();
    for (CompletingLine l : lines) {
      OriginalLine o = originals.get(l.returnOfLineId());
      if (o == null || o.invoiceId() == null || o.postedLineId() == null) {
        throw (ConflictException) new ConflictException("NOT_RETURNABLE", "Line " + l.returnOfLineId()
            + " brought back wasn't posted").param("lineId", l.returnOfLineId());
      }
      boolean adjustment = l.kind() == LineKind.PRICE_ADJUSTMENT;
      groups.computeIfAbsent(new Group(o.invoiceId(), !adjustment && l.locationId() != null ? l.locationId()
          : cart.locationId()), g -> new ArrayList<>()).add(l);
    }
    // the returns before the adjustments: in each credit note, and the credit notes with one last
    List<Map.Entry<Group, List<CompletingLine>>> ordered = new ArrayList<>(groups.entrySet());
    ordered.forEach(e -> e.getValue().sort(java.util.Comparator.comparing(l -> l.kind() == LineKind.PRICE_ADJUSTMENT)));
    ordered.sort(java.util.Comparator.comparing(e -> e.getValue().stream()
        .anyMatch(l -> l.kind() == LineKind.PRICE_ADJUSTMENT)));
    List<PostedSale> out = new ArrayList<>();
    for (Map.Entry<Group, List<CompletingLine>> g : ordered) {
      List<SalesApi.CreditLine> credited = g.getValue().stream().map(l -> l.kind() == LineKind.PRICE_ADJUSTMENT
          ? new SalesApi.CreditLine(originals.get(l.returnOfLineId()).postedLineId(), l.quantity(), false,
              l.salesStaffId(), l.lineAmount().negate())
          : new SalesApi.CreditLine(originals.get(l.returnOfLineId()).postedLineId(), l.quantity(), true,
              l.salesStaffId())).toList();
      PostedSale credit = sales.postCredit(uow, rc, new SalesApi.Credit(date, g.getKey().invoiceId(),
          g.getKey().locationId(), receiptNo, credited));
      for (int i = 0; i < g.getValue().size() && i < credit.lineIds().size(); i++) {
        postedLines.put(g.getValue().get(i).id(), credit.lineIds().get(i));
      }
      out.add(credit);
    }
    return out;
  }

  /**
   * The invoice of a cart's sale lines: as priced, to the customer, dated
   * the session's business date; its totals the sale lines' (a cart's are
   * net of its returns in an exchange). The cart's discount is the sale
   * lines' alone.
   */
  private static SalesApi.Sale sale(CompletingCart cart, List<CompletingLine> lines, long customerId,
      LocalDate date, String receiptNo, LocalDate dueDate) {
    List<SalesApi.SaleLine> out = new ArrayList<>();
    BigDecimal subtotal = BigDecimal.ZERO, taxTotal = BigDecimal.ZERO;
    for (CompletingLine l : lines) {
      out.add(new SalesApi.SaleLine(l.productId(), l.description(), l.quantity(), l.unitOfMeasureId(),
          l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(), l.priceOverrideReasonCode(),
          l.discountPercent(), l.discountAmount(), l.discountReasonCode(), l.orderDiscountAmount(),
          l.taxCategoryCode(), l.lineAmount(), l.taxAmount(), l.salesStaffId(), l.priceDate(),
          l.priceDateReasonCode()));
      subtotal = subtotal.add(l.lineAmount());
      taxTotal = taxTotal.add(l.taxAmount());
    }
    return new SalesApi.Sale(date, customerId, cart.currencyId(), cart.placeOfSupply(), cart.locationId(),
        receiptNo, cart.salesStaffId(), cart.discountPercent(), cart.discountAmount(), cart.discountReasonCode(),
        cart.lineDiscountTotal(), cart.orderDiscountTotal(), subtotal, taxTotal, subtotal.add(taxTotal), out,
        dueDate, taxExemption(cart));
  }

  /** The cart's tax exemption, for its invoice and its credit notes without a receipt (§19.7); null: none. */
  private static SalesApi.TaxExemption taxExemption(CompletingCart cart) {
    return cart.taxExemptionCode() == null ? null
        : new SalesApi.TaxExemption(cart.taxExemptionCode(), cart.taxExemptionNumber(), cart.taxExemptionHolder());
  }

  /**
   * The credit notes of a cart's returns without a receipt (§33.10, step
   * 5b), posted with no invoice: one per location its lines go back to (a
   * line's own, else the cart's), to the cart's customer or the walk-in, at
   * the price and taxes the cart gave them, above zero (SalesApi.postReturn:
   * taxed again on its date, the stock back at the location's average cost).
   */
  private List<PostedSale> noReceiptCredits(UnitOfWork uow, RequestContext rc, CompletingCart cart,
      List<CompletingLine> lines, long customerId, LocalDate date, String receiptNo, Map<Long, Long> postedLines) {
    Map<Long, List<CompletingLine>> byLocation = new LinkedHashMap<>();
    for (CompletingLine l : lines) {
      byLocation.computeIfAbsent(l.locationId() != null ? l.locationId() : cart.locationId(),
          k -> new ArrayList<>()).add(l);
    }
    List<PostedSale> out = new ArrayList<>();
    for (Map.Entry<Long, List<CompletingLine>> g : byLocation.entrySet()) {
      List<SalesApi.SaleLine> credited = new ArrayList<>();
      BigDecimal subtotal = BigDecimal.ZERO, taxTotal = BigDecimal.ZERO;
      for (CompletingLine l : g.getValue()) {
        BigDecimal amount = l.lineAmount().negate(), tax = l.taxAmount().negate();
        credited.add(new SalesApi.SaleLine(l.productId(), l.description(), l.quantity(), l.unitOfMeasureId(),
            l.unitQuantity(), l.stockQuantity(), null, l.unitPrice(), null, null, null, null, BigDecimal.ZERO,
            l.taxCategoryCode(), amount, tax, l.salesStaffId(), null, null));
        subtotal = subtotal.add(amount);
        taxTotal = taxTotal.add(tax);
      }
      PostedSale credit = sales.postReturn(uow, rc, new SalesApi.Sale(date, customerId, cart.currencyId(),
          cart.placeOfSupply(), g.getKey(), receiptNo, cart.salesStaffId(), null, null, null, BigDecimal.ZERO,
          BigDecimal.ZERO, subtotal, taxTotal, subtotal.add(taxTotal), credited, null, taxExemption(cart)));
      mapPosted(g.getValue(), credit, postedLines);
      out.add(credit);
    }
    return out;
  }

  /** Each cart line to the document line it was posted as, in order. */
  private static void mapPosted(List<CompletingLine> lines, PostedSale posted, Map<Long, Long> postedLines) {
    for (int i = 0; i < lines.size() && i < posted.lineIds().size(); i++) {
      postedLines.put(lines.get(i).id(), posted.lineIds().get(i));
    }
  }

  /** What the tenders' entry settles: "invoice 0003-000042, credit notes CN-000007, CN-000008". */
  private static String names(PostedSale invoice, List<PostedSale> credits) {
    List<String> parts = new ArrayList<>();
    if (invoice != null) {
      parts.add("invoice " + invoice.invoiceNo());
    }
    if (!credits.isEmpty()) {
      parts.add((credits.size() > 1 ? "credit notes " : "credit note ")
          + String.join(", ", credits.stream().map(PostedSale::invoiceNo).toList()));
    }
    return String.join(", ", parts);
  }

  /** The tenders' entry with the store's dimension; the GL's refusals as 409 JOURNAL_ENTRY_REFUSED. */
  private JournalEntryRef postTenders(UnitOfWork uow, RequestContext rc, TillRegister register,
      GeneralLedgerApi.JournalEntryRequest entry) {
    if (entry.lines().isEmpty()) {
      return null; // an even exchange: nothing paid, the documents' receivables net to zero
    }
    try {
      return generalLedger.post(uow, rc, CheckoutJournal.tagged(entry, tills.storeDimensions(uow, rc, register)));
    } catch (ValidationFailedException e) {
      List<String> problems = e.fieldErrors().stream().map(f -> f.code()).distinct().toList();
      throw (ConflictException) new ConflictException("JOURNAL_ENTRY_REFUSED",
          "The general ledger refused the payment's entry (" + String.join(", ", problems)
              + "): check the POS setup's and the tender types' accounts").param("problems", problems);
    }
  }

  private List<StoredPayment> payments(UnitOfWork uow, RequestContext rc, long id) {
    return loadPayments.execute(uow, new LoadPaymentsOperation.Input(rc.companyId(), id));
  }
}
