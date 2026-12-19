package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.JournalEntryRef;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.JournalEntryRequest;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.LineRequest;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.NewEntry;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications.Applied;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications.Ask;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PaymentRepository.MethodRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PaymentRepository.NewPayment;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PaymentRepository.PaymentRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterSourceType;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingSetup;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ApplyLedgerEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindPaymentMethodOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.InsertPaymentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadPostingSetupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LockPaymentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.MarkPaymentPostedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.MarkPaymentReversedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordLedgerEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.UnapplyLedgerOperation;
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
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Payments in the back office and applying the customer ledger
 * (docs/ARCHITECTURE.md §33.15 step 7), each in one transaction.
 * <ul>
 * <li><b>post</b>: a payment is posted as it is created. Its gapless number
 * (PAY-), the entry debiting its method's account and crediting
 * receivables, its PAYMENT entry in the customer ledger, applied to the
 * customer's open entries (the oldest due date first, or as listed); what it
 * doesn't settle stays open as a credit. An Idempotency-Key replays a
 * retry.</li>
 * <li><b>reverse</b>: its applications undone, the mirror entry, a
 * PAYMENT_REVERSAL entry applied to it (both settled: what it paid is owed
 * again), REVERSED.</li>
 * <li><b>apply</b> an open entry to others, <b>unapply</b> an entry's
 * applications or one of them.</li>
 * </ul>
 * Nothing here posts to the sales register: a payment is no sale (§28.12).
 */
public class SalesPaymentService {

  public static final String DOCUMENT_TYPE = "sales.payment";
  public static final String READ = SalesModule.PAYMENT + ".read";
  public static final String POST_PERMISSION = SalesModule.PAYMENT + ".post";
  public static final String REVERSE_PERMISSION = SalesModule.PAYMENT + ".reverse";
  public static final String APPLY_PERMISSION = SalesModule.LEDGER + ".apply";
  private static final String IDEMPOTENCY_SCOPE = "sales.payment.post";

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final CustomersApi customers;
  private final CompanyApi company;
  private final GeneralLedgerApi generalLedger;
  private final DocumentNumbers numbers;
  private final Idempotency idempotency;
  private final Clock clock;
  private final LoadPostingSetupOperation loadSetup;
  private final FindPaymentMethodOperation findMethod;
  private final InsertPaymentOperation insertPayment;
  private final MarkPaymentPostedOperation markPosted;
  private final LockPaymentOperation lockPayment;
  private final MarkPaymentReversedOperation markReversed;
  private final RecordLedgerEntryOperation recordLedgerEntry;
  private final ApplyLedgerEntryOperation applyEntry;
  private final UnapplyLedgerOperation unapply;

  public SalesPaymentService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, CustomersApi customers,
      CompanyApi company, GeneralLedgerApi generalLedger, DocumentNumbers numbers, Idempotency idempotency,
      Clock clock, LoadPostingSetupOperation loadSetup, FindPaymentMethodOperation findMethod,
      InsertPaymentOperation insertPayment, MarkPaymentPostedOperation markPosted, LockPaymentOperation lockPayment,
      MarkPaymentReversedOperation markReversed, RecordLedgerEntryOperation recordLedgerEntry,
      ApplyLedgerEntryOperation applyEntry, UnapplyLedgerOperation unapply) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.customers = customers;
    this.company = company;
    this.generalLedger = generalLedger;
    this.numbers = numbers;
    this.idempotency = idempotency;
    this.clock = clock;
    this.loadSetup = loadSetup;
    this.findMethod = findMethod;
    this.insertPayment = insertPayment;
    this.markPosted = markPosted;
    this.lockPayment = lockPayment;
    this.markReversed = markReversed;
    this.recordLedgerEntry = recordLedgerEntry;
    this.applyEntry = applyEntry;
    this.unapply = unapply;
  }

  /** A posted payment's id, and whether it is a retry's answer. */
  public record Posted(long id, boolean replayed) {
  }

  // ---- posting ----

  /**
   * POST /sales/payments (sales.payment.post).
   *
   * @param idempotencyHeader the Idempotency-Key header, or null
   */
  public Posted post(RequestContext rc, JsonNode body, String idempotencyHeader) {
    permissions.require(rc, POST_PERMISSION);
    PaymentForms.Receipt receipt = PaymentForms.receipt(body);
    IdempotencyKey key = IdempotencyKey.fromHeader(rc.companyId(), rc.userId(), IDEMPOTENCY_SCOPE,
        idempotencyHeader);
    String hash = Idempotency.hash(body);
    boolean[] replayed = { false };
    long id = uowFactory.execute(uow -> {
      if (key != null) {
        Optional<String> done = idempotency.begin(uow, key, hash);
        if (done.isPresent()) {
          replayed[0] = true;
          return Long.parseLong(done.get());
        }
      }
      long posted = post(uow, rc, receipt);
      if (key != null) {
        idempotency.complete(uow, key, String.valueOf(posted));
      }
      return posted;
    });
    return new Posted(id, replayed[0]);
  }

  /**
   * Everything that can refuse without the ledgers comes first: the
   * customer, the method, the amount, the setup. Then the number, the
   * payment, its GL entry, its ledger entry and what it settles.
   */
  private long post(UnitOfWork uow, RequestContext rc, PaymentForms.Receipt r) {
    long companyId = rc.companyId();
    LocalDate date = r.paymentDate() != null ? r.paymentDate() : rc.workDate();
    int decimals = company.baseCurrency(uow, companyId).getDefaultFractionDigits();
    Validation v = Validation.check();
    Optional<CustomerInfo> customer = customers.customer(uow, companyId, r.customerId());
    if (customer.isEmpty()) {
      v.add("customerId", "INVALID_REFERENCE", "no such customer");
    }
    Optional<MethodRow> method = findMethod.execute(uow, new FindPaymentMethodOperation.Input(companyId,
        r.paymentMethodId()));
    if (method.isEmpty()) {
      v.add("paymentMethodId", "INVALID_REFERENCE", "no such payment method");
    } else if (!method.get().isEnabled()) {
      v.add("paymentMethodId", "DISABLED", "the payment method is disabled");
    }
    v.maxScale("amount", r.amount(), decimals);
    v.throwIfInvalid();
    Long receivables = loadSetup.execute(uow, companyId).map(PostingSetup::receivablesAccountId).orElse(null);
    if (receivables == null) {
      throw (ConflictException) new ConflictException("SALES_SETUP_INCOMPLETE",
          "The sales setup lacks the accounts this payment posts to: receivablesAccountId")
          .param("missing", List.of(SalesSetup.RECEIVABLES_ACCOUNT_ID.name()));
    }

    Instant now = clock.instant();
    String paymentNo = numbers.next(uow, NumberRequest.of(companyId, DOCUMENT_TYPE));
    long paymentId = insertPayment.execute(uow, new InsertPaymentOperation.Input(companyId, new NewPayment(paymentNo,
        r.customerId(), date, r.paymentMethodId(), r.amount(), r.reference(), r.notes()), now, rc.userId()));
    JournalEntryRef entry;
    try {
      entry = generalLedger.post(uow, rc, JournalEntryRequest.of(date, "Payment " + paymentNo + " - "
          + customer.get().name())
          .source(DOCUMENT_TYPE, paymentId, paymentNo)
          .line(LineRequest.debit(method.get().glAccountId(), r.amount()))
          .line(LineRequest.credit(receivables, r.amount())));
    } catch (ValidationFailedException e) {
      // an account that no longer takes postings: not a field of the payment
      List<String> problems = e.fieldErrors().stream().map(f -> f.code()).distinct().toList();
      throw (ConflictException) new ConflictException("JOURNAL_ENTRY_REFUSED",
          "The general ledger refused the payment's entry (" + String.join(", ", problems)
              + "): check the payment method's account and the sales setup's").param("problems", problems);
    }
    long ledgerEntryId = recordLedgerEntry.execute(uow, new NewEntry(companyId, r.customerId(), date, null,
        LedgerEntryType.PAYMENT, r.amount().negate(), null, RegisterSourceType.SALES_PAYMENT, paymentId, paymentNo,
        null, null, now, rc.userId()));
    applyEntry.execute(uow, new ApplyLedgerEntryOperation.Input(companyId, ledgerEntryId, r.asks(), date, decimals,
        PaymentForms.APPLICATIONS, now, rc.userId()));
    markPosted.execute(uow, new MarkPaymentPostedOperation.Input(companyId, paymentId, paymentNo, r.amount(),
        entry.id(), ledgerEntryId, rc.userId(), rc.requestId(), now));
    return paymentId;
  }

  // ---- reversal ----

  /** POST /sales/payments/{id}/reverse (sales.payment.reverse). */
  public void reverse(RequestContext rc, long paymentId, JsonNode body) {
    permissions.require(rc, REVERSE_PERMISSION);
    PaymentForms.Reversal form = PaymentForms.reversal(body);
    long companyId = rc.companyId();
    uowFactory.execute(uow -> {
      PaymentRow p = lockPayment.execute(uow, new LockPaymentOperation.Input(companyId, paymentId))
          .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "salesPayment not found"));
      if (p.status() == SalesPaymentStatus.REVERSED) {
        throw new ConflictException("PAYMENT_ALREADY_REVERSED", "The payment has already been reversed");
      }
      if (form.version() != null && form.version() != p.version()) {
        throw new ConflictException("VERSION_CONFLICT", "salesPayment was changed by someone else; reload and retry");
      }
      LocalDate date = form.reversalDate() != null ? form.reversalDate() : rc.workDate();
      if (date.isBefore(p.paymentDate())) {
        throw ValidationFailedException.field("reversalDate", "BEFORE_PAYMENT",
            "a payment can't be reversed before its own date");
      }
      Instant now = clock.instant();
      unapply.execute(uow, new UnapplyLedgerOperation.Input(companyId, p.ledgerEntryId(), null, true, now,
          rc.userId()));
      JournalEntryRef mirror = generalLedger.reverse(uow, rc, p.journalEntryId(), date,
          "Reversal of payment " + p.paymentNo());
      recordLedgerEntry.execute(uow, new NewEntry(companyId, p.customerId(), date, null,
          LedgerEntryType.PAYMENT_REVERSAL, p.amount(), null, RegisterSourceType.SALES_PAYMENT, p.id(),
          p.paymentNo(), null, p.ledgerEntryId(), now, rc.userId()));
      markReversed.execute(uow, new MarkPaymentReversedOperation.Input(companyId, p.id(), date, form.reason(),
          mirror.id(), rc.userId(), rc.requestId(), now));
      return null;
    });
  }

  // ---- applying the ledger ----

  /**
   * POST /sales/customer-ledger/{id}/apply (sales.customerLedger.apply):
   * the oldest due date first without a body's applications.
   */
  public void apply(RequestContext rc, long entryId, JsonNode body) {
    permissions.require(rc, APPLY_PERMISSION);
    List<Ask> asks = PaymentForms.application(body);
    long companyId = rc.companyId();
    uowFactory.execute(uow -> {
      int decimals = company.baseCurrency(uow, companyId).getDefaultFractionDigits();
      List<Applied> done = applyEntry.execute(uow, new ApplyLedgerEntryOperation.Input(companyId, entryId, asks,
          rc.workDate(), decimals, PaymentForms.APPLICATIONS, clock.instant(), rc.userId()));
      if (done.isEmpty() && asks == null) {
        throw new ConflictException("NOTHING_TO_SETTLE",
            "The customer has nothing open the other way for this entry to settle");
      }
      return null;
    });
  }

  /** POST /sales/customer-ledger/{id}/unapply (sales.customerLedger.apply): every application of the entry. */
  public void unapplyEntry(RequestContext rc, long entryId) {
    permissions.require(rc, APPLY_PERMISSION);
    uowFactory.execute(uow -> unapply.execute(uow, new UnapplyLedgerOperation.Input(rc.companyId(), entryId, null,
        false, clock.instant(), rc.userId())));
  }

  /** POST /sales/customer-ledger-applications/{id}/unapply (sales.customerLedger.apply). */
  public void unapplyOne(RequestContext rc, long applicationId) {
    permissions.require(rc, APPLY_PERMISSION);
    uowFactory.execute(uow -> unapply.execute(uow, new UnapplyLedgerOperation.Input(rc.companyId(), null,
        applicationId, false, clock.instant(), rc.userId())));
  }
}
