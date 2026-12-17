package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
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
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindTenderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCompletionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadKeptByTenderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadReturnOriginalsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.SetPostedLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.OriginalLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadPaymentsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadSessionAccountsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordPaymentOperation;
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
 * digits). Non-cash tenders pay exactly; cash in whole nickels, rounded and
 * given change when it settles the cart (Tendering).</li>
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
 */
public class PosCheckoutService {

  /** The receipts' document type: gapless, one counter per register. */
  public static final String RECEIPT_TYPE = "pos.receipt";
  public static final String RECEIPT_REGISTER = "REGISTER";
  static final String PAY_SCOPE = "pos.cart.payment";
  static final String COMPLETE_SCOPE = "pos.cart.complete";

  /** A refund on a tender the original receipts weren't paid with, or beyond what they kept on it. */
  public static final String REFUND_OTHER_TENDER = "pos.refund.otherTender";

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

  public PosCheckoutService(UnitOfWorkFactory uowFactory, TillService tills, PosCartService carts, SalesApi sales,
      GeneralLedgerApi generalLedger, DocumentNumbers numbers, Idempotency idempotency, Clock clock,
      FindTenderOperation findTender, LoadPaymentsOperation loadPayments, RecordPaymentOperation recordPayment,
      VoidPaymentOperation voidPayment, LoadCompletionOperation loadCompletion,
      LoadSessionAccountsOperation loadAccounts, CompleteCartOperation completeCart, TillApprovals approvals,
      LoadReturnOriginalsOperation loadOriginals, LoadKeptByTenderOperation loadKept,
      SetPostedLinesOperation setPostedLines) {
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
   * (cardLast4 INVALID_VALUE unless 4 digits); a field the tender doesn't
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
   */
  public Answer pay(RequestContext rc, String deviceKey, long id, JsonNode body, String idempotencyHeader) {
    CheckoutForms.Pay form = CheckoutForms.pay(body);
    IdempotencyKey key = IdempotencyKey.fromHeader(rc.companyId(), rc.userId(), PAY_SCOPE + "." + id,
        idempotencyHeader);
    String hash = Idempotency.hash(TillApprovals.withoutApproval(body));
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
    if (cart.lines() == 0) {
      throw new ConflictException("EMPTY_CART", "The cart has no lines: nothing to pay for");
    }
    Tender tender = checkTender(uow, rc, till.register(), form);
    List<StoredPayment> payments = payments(uow, rc, id);
    Tendering.State state = Tendering.of(cart.total(), CheckoutViews.approved(payments));
    if (state.settled()) {
      throw new ConflictException("ALREADY_PAID", "The cart is paid: complete it");
    }
    boolean refund = cart.total().signum() < 0;
    Validation v = Validation.check();
    boolean cash = tender.kind() == TenderKind.CASH;
    if (refund) {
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
    Long approvedBy = refund ? refundApprover(uow, rc, till, id, tender, form, payments) : null;
    long paymentId = recordPayment.execute(uow, new RecordPaymentOperation.Input(
        new PosCheckoutRepository.NewPayment(rc.companyId(), id, tender.id(),
            refund ? form.amount().negate() : form.amount(), form.reference(), form.bank(), form.cardLast4(),
            tills.employee(rc), approvedBy, clock.instant(), rc.userId()), rc.requestId()));
    if (key != null) {
      idempotency.complete(uow, key, String.valueOf(paymentId));
    }
    return false;
  }

  /**
   * Who approved a refund on {@code tender}: null when the receipts its
   * cart's returns come from still hold enough on that tender type (what
   * they kept, less earlier returns' refunds and this cart's), or when the
   * cashier holds pos.refund.otherTender; else the approval's employee (403
   * without one).
   */
  private Long refundApprover(UnitOfWork uow, RequestContext rc, Till till, long id, Tender tender,
      CheckoutForms.Pay form, List<StoredPayment> payments) {
    List<Long> returned = loadCompletion.execute(uow, new LoadCompletionOperation.Input(rc.companyId(), id))
        .orElseThrow().lines().stream().filter(l -> l.kind() == LineKind.RETURN)
        .map(PosCheckoutRepository.CompletingLine::returnOfLineId).distinct().toList();
    List<Long> receipts = loadOriginals.execute(uow, new LoadReturnOriginalsOperation.Input(rc.companyId(),
        returned)).values().stream().map(OriginalLine::transactionId).distinct().toList();
    BigDecimal held = loadKept.execute(uow, new LoadKeptByTenderOperation.Input(rc.companyId(), receipts))
        .getOrDefault(tender.id(), BigDecimal.ZERO);
    for (StoredPayment p : payments) {
      if (p.status() == PaymentStatus.APPROVED && p.tenderTypeId() == tender.id()) {
        held = held.add(p.amount()); // this cart's refunds, below zero
      }
    }
    if (form.amount().compareTo(held) <= 0) {
      return null;
    }
    return approvals.requireOrApprove(uow, rc, till, REFUND_OTHER_TENDER, form.approval());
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
          v.required("reference", form.reference());
          if (form.cardLast4() == null) {
            v.required("cardLast4", null);
          } else if (!LAST4.matcher(form.cardLast4()).matches()) {
            v.add("cardLast4", "INVALID_VALUE", "must be the card's last 4 digits");
          }
          notApplicable(v, "bank", form.bank());
        }
        case GIFT_CARD, STORE_CREDIT -> v.add("tenderTypeId", "TENDER_NOT_SUPPORTED", "tender type "
            + tender.code() + " (" + tender.kind() + ") isn't taken yet", Validation.params("code", tender.code(),
                "kind", tender.kind().name()));
      }
    }
    v.throwIfInvalid();
    return tender;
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
   * terminal too.
   */
  public Map<String, Object> voidPayment(RequestContext rc, String deviceKey, long id, long paymentId) {
    uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      carts.atTheTill(uow, rc, till, id);
      StoredPayment payment = payments(uow, rc, id).stream().filter(p -> p.id() == paymentId).findFirst()
          .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Payment " + paymentId + " not found"));
      if (payment.status() != PaymentStatus.APPROVED) {
        throw (ConflictException) new ConflictException("PAYMENT_NOT_APPROVED", "The payment is "
            + payment.status()).param("status", payment.status().name());
      }
      voidPayment.execute(uow, new VoidPaymentOperation.Input(rc.companyId(), paymentId, tills.employee(rc),
          clock.instant(), rc.userId(), rc.requestId()));
      return null;
    });
    return carts.answer(rc, id, List.of());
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
   */
  public Answer complete(RequestContext rc, String deviceKey, long id, JsonNode body, String idempotencyHeader) {
    CheckoutForms.Complete form = CheckoutForms.complete(body);
    IdempotencyKey key = IdempotencyKey.fromHeader(rc.companyId(), rc.userId(), COMPLETE_SCOPE + "." + id,
        idempotencyHeader);
    String hash = Idempotency.hash(body);
    boolean replayed = uowFactory.execute(uow -> {
      if (key != null && idempotency.begin(uow, key, hash).isPresent()) {
        return true;
      }
      // the register locked: its receipts are numbered one after the other
      Till till = tills.till(uow, rc, deviceKey, true);
      TillRegister register = till.register();
      StoredSession session = tills.openSession(uow, rc, register, false);
      StoredCart stored = carts.atTheTill(uow, rc, till, id);
      if (form.version() != null && form.version() != stored.version()) {
        throw new ConflictException("VERSION_CONFLICT", "The cart changed since it was read");
      }
      if (stored.lines() == 0) {
        throw new ConflictException("EMPTY_CART", "The cart has no lines: void it instead");
      }
      LoadCompletionOperation.Output loaded = loadCompletion.execute(uow, new LoadCompletionOperation.Input(
          rc.companyId(), id)).orElseThrow();
      CompletingCart cart = loaded.cart();
      List<StoredPayment> approved = payments(uow, rc, id).stream()
          .filter(p -> p.status() == PaymentStatus.APPROVED).toList();
      Tendering.State state = Tendering.of(cart.total(), CheckoutViews.approved(approved));
      if (!state.settled()) {
        throw (ConflictException) new ConflictException("BALANCE_DUE", "The cart isn't paid: "
            + state.balance().toPlainString() + " is left").param("balance", state.balance())
            .param("cashDue", state.cashDue());
      }
      SessionAccounts accounts = loadAccounts.execute(uow, new LoadSessionAccountsOperation.Input(
          rc.companyId()));
      Map<Long, BigDecimal> kept = kept(register, approved, state, accounts);

      // the receipt, then the invoice (or the credit notes) under it
      LocalDate date = session.businessDate();
      List<CompletingLine> lines = loaded.lines();
      boolean returns = lines.stream().anyMatch(l -> l.kind() == LineKind.RETURN);
      if (returns && lines.stream().anyMatch(l -> l.kind() == LineKind.SALE)) {
        throw new ConflictException("MIXED_CART", "The cart sells and takes back: not until exchanges");
      }
      String receiptNo = numbers.next(uow, NumberRequest.of(rc.companyId(), RECEIPT_TYPE)
          .param(RECEIPT_REGISTER, String.valueOf(register.id())));
      Map<Long, Long> postedLines = new LinkedHashMap<>();
      List<PostedSale> documents = new ArrayList<>();
      if (returns) {
        documents.addAll(credits(uow, rc, cart, lines, date, receiptNo, postedLines));
      } else {
        long walkIn = cart.customerId() != null ? cart.customerId() : register.walkInCustomerId();
        PostedSale sale = sales.postSale(uow, rc, sale(cart, lines, walkIn, date, receiptNo));
        for (int i = 0; i < lines.size() && i < sale.lineIds().size(); i++) {
          postedLines.put(lines.get(i).id(), sale.lineIds().get(i));
        }
        documents.add(sale);
      }
      BigDecimal posted = documents.stream().map(PostedSale::total).reduce(BigDecimal.ZERO, BigDecimal::add);
      if (returns) {
        posted = posted.negate();
      }
      if (posted.compareTo(cart.total()) != 0) {
        throw (ConflictException) new ConflictException("CART_TOTAL_CHANGED", "The posted total is "
            + posted.toPlainString() + ", not the cart's " + cart.total().toPlainString()
            + ": change the cart to price it again").param("invoiceTotal", posted)
            .param("cartTotal", cart.total());
      }
      long customerId = documents.get(0).customerId();

      // the tenders' entry, the payment (or refunds) in the customer ledger, the register entry
      Map<Long, BigDecimal> receivables = new LinkedHashMap<>();
      documents.forEach(d -> receivables.merge(d.receivablesAccountId(), d.amounts().total(), BigDecimal::add));
      String names = (returns ? documents.size() > 1 ? "credit notes " : "credit note " : "invoice ")
          + String.join(", ", documents.stream().map(PostedSale::invoiceNo).toList());
      JournalEntryRef entry = postTenders(uow, rc, register, CheckoutJournal.tenders(date, id, receiptNo, names,
          kept, state.cashRounding(), accounts.roundingAccountId(), receivables));
      List<SalesApi.RegisterLink> links = new ArrayList<>();
      List<SalesApi.RegisterLink> ledgerLinks = new ArrayList<>();
      BigDecimal gross = BigDecimal.ZERO, discount = BigDecimal.ZERO, net = BigDecimal.ZERO, tax = BigDecimal.ZERO,
          total = BigDecimal.ZERO;
      for (PostedSale d : documents) {
        SalesApi.LedgerPayment money = new SalesApi.LedgerPayment(d.customerId(), date,
            RegisterSourceType.POS_TRANSACTION, id, receiptNo, d.amounts().total().abs(), d.ledgerEntryId());
        long moneyEntry = returns ? sales.recordRefund(uow, rc, money) : sales.recordPayment(uow, rc, money);
        links.add(new SalesApi.RegisterLink(returns ? RegisterLinkKind.CREDIT_NOTE : RegisterLinkKind.INVOICE,
            d.invoiceId(), d.invoiceNo()));
        links.add(new SalesApi.RegisterLink(RegisterLinkKind.GL_ENTRY, d.journalEntryId(), d.journalEntryNo()));
        ledgerLinks.add(new SalesApi.RegisterLink(RegisterLinkKind.CUSTOMER_LEDGER_ENTRY, d.ledgerEntryId(),
            d.invoiceNo()));
        ledgerLinks.add(new SalesApi.RegisterLink(RegisterLinkKind.CUSTOMER_LEDGER_ENTRY, moneyEntry, receiptNo));
        SalesApi.RegisterAmounts a = d.amounts();
        gross = gross.add(a.gross());
        discount = discount.add(a.discount());
        net = net.add(a.net());
        tax = tax.add(a.tax());
        total = total.add(a.total());
      }
      links.add(new SalesApi.RegisterLink(RegisterLinkKind.GL_ENTRY, entry.id(), entry.entryNo()));
      links.addAll(ledgerLinks);
      long registerEntry = sales.register(uow, rc, new SalesApi.RegisterEntry(date,
          RegisterSourceType.POS_TRANSACTION, id, receiptNo, customerId, null, null, register.storeSiteId(),
          rc.userId(), new SalesApi.RegisterAmounts(gross, discount, net, tax, total, BigDecimal.ZERO,
              BigDecimal.ZERO, state.kept(), state.change(), state.cashRounding(), BigDecimal.ZERO), links));

      setPostedLines.execute(uow, new SetPostedLinesOperation.Input(rc.companyId(), postedLines));
      Instant now = clock.instant();
      completeCart.execute(uow, new CompleteCartOperation.Input(new PosCheckoutRepository.Completion(
          rc.companyId(), id, receiptNo, date, now, tills.employee(rc), customerId,
          returns ? null : documents.get(0).invoiceId(), entry.id(), registerEntry, state.kept(), state.change(),
          state.cashRounding(), rc.userId()), rc.requestId()));
      if (key != null) {
        idempotency.complete(uow, key, receiptNo);
      }
      return false;
    });
    return new Answer(carts.answer(rc, id, List.of()), replayed);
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
   * The credit notes of a cart of returns, posted: one per original invoice
   * and location its lines go back to (a line's own, else the cart's), its
   * lines in the cart's order, each to the sales staff of the line it brings
   * back. Each cart line's credit note line goes to {@code postedLines}.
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
      groups.computeIfAbsent(new Group(o.invoiceId(), l.locationId() != null ? l.locationId()
          : cart.locationId()), g -> new ArrayList<>()).add(l);
    }
    List<PostedSale> out = new ArrayList<>();
    for (Map.Entry<Group, List<CompletingLine>> g : groups.entrySet()) {
      List<SalesApi.CreditLine> credited = g.getValue().stream().map(l -> new SalesApi.CreditLine(
          originals.get(l.returnOfLineId()).postedLineId(), l.quantity(), true, l.salesStaffId())).toList();
      PostedSale credit = sales.postCredit(uow, rc, new SalesApi.Credit(date, g.getKey().invoiceId(),
          g.getKey().locationId(), receiptNo, credited));
      for (int i = 0; i < g.getValue().size() && i < credit.lineIds().size(); i++) {
        postedLines.put(g.getValue().get(i).id(), credit.lineIds().get(i));
      }
      out.add(credit);
    }
    return out;
  }

  /** The invoice of a cart: its lines as priced, to the customer, dated the session's business date. */
  private static SalesApi.Sale sale(CompletingCart cart, List<CompletingLine> lines, long customerId,
      LocalDate date, String receiptNo) {
    List<SalesApi.SaleLine> out = new ArrayList<>();
    for (CompletingLine l : lines) {
      out.add(new SalesApi.SaleLine(l.productId(), l.description(), l.quantity(), l.unitOfMeasureId(),
          l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(), l.priceOverrideReasonCode(),
          l.discountPercent(), l.discountAmount(), l.discountReasonCode(), l.orderDiscountAmount(),
          l.taxCategoryCode(), l.lineAmount(), l.taxAmount(), l.salesStaffId()));
    }
    return new SalesApi.Sale(date, customerId, cart.currencyId(), cart.placeOfSupply(), cart.locationId(),
        receiptNo, cart.salesStaffId(), cart.discountPercent(), cart.discountAmount(), cart.discountReasonCode(),
        cart.lineDiscountTotal(), cart.orderDiscountTotal(), cart.subtotal(), cart.taxTotal(), cart.total(), out);
  }

  /** The tenders' entry with the store's dimension; the GL's refusals as 409 JOURNAL_ENTRY_REFUSED. */
  private JournalEntryRef postTenders(UnitOfWork uow, RequestContext rc, TillRegister register,
      GeneralLedgerApi.JournalEntryRequest entry) {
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
