package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.StoredPayment;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.JournalQuery;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.JournalRow;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.JournalTender;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.NewPrint;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.ReceiptLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.ReceiptSource;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.StoredPrint;
import com.lesconstructionssapete.stempyerpserver.modules.pos.TillService.Till;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindReceiptPrintOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadPaymentsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadReceiptOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordReceiptPrintOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.SearchJournalOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.Idempotency;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * Receipts and the electronic journal (docs/ARCHITECTURE.md §33.14,
 * §33.15 step 4e), orchestrator.
 *
 * <ul>
 * <li><b>Print</b> at the till: a completed transaction of the till's store,
 * or a saved quote of any store (§33.15 step 9c: kind QUOTE, never a copy,
 * since a quote may change between prints),
 * recorded (pos_receipt_prints) so the first receipt of a kind is the
 * original and every later one a copy, marked "COPY"; a copy needs
 * pos.receipt.reprint. Answers the receipt, its layout, and the printer's
 * bytes with where to send them (§33.14).</li>
 * <li><b>Preview</b> in the back office: the same receipt, always marked
 * "COPY", recorded nowhere.</li>
 * <li><b>The journal</b> at the till: the store's completed and voided
 * transactions, newest first, by register, session, employee, status, date or
 * receipt number (pos.report.read).</li>
 * </ul>
 * The receipt's language: the request's, else the customer's, else the
 * company's. Its width: the request's, else the workstation's printer, else
 * 48 columns.
 */
public class PosReceiptService {

  public static final String REPRINT = "pos.receipt.reprint";
  static final String PRINT_SCOPE = "pos.receipt.print";
  private static final DateTimeFormatter LOCAL_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

  private final UnitOfWorkFactory uowFactory;
  private final TillService tills;
  private final StaffApi staff;
  private final CompanyHeaders companies;
  private final Messages messages;
  private final TillApprovals approvals;
  private final Idempotency idempotency;
  private final Clock clock;
  private final LoadReceiptOperation loadReceipt;
  private final LoadPaymentsOperation loadPayments;
  private final RecordReceiptPrintOperation recordPrint;
  private final FindReceiptPrintOperation findPrint;
  private final SearchJournalOperation searchJournal;

  public PosReceiptService(UnitOfWorkFactory uowFactory, TillService tills, StaffApi staff,
      CompanyHeaders companies, Messages messages, TillApprovals approvals, Idempotency idempotency,
      Clock clock, LoadReceiptOperation loadReceipt, LoadPaymentsOperation loadPayments,
      RecordReceiptPrintOperation recordPrint, FindReceiptPrintOperation findPrint,
      SearchJournalOperation searchJournal) {
    this.uowFactory = uowFactory;
    this.tills = tills;
    this.staff = staff;
    this.companies = companies;
    this.messages = messages;
    this.approvals = approvals;
    this.idempotency = idempotency;
    this.clock = clock;
    this.loadReceipt = loadReceipt;
    this.loadPayments = loadPayments;
    this.recordPrint = recordPrint;
    this.findPrint = findPrint;
    this.searchJournal = searchJournal;
  }

  /** An answer, and whether it replays an earlier request (Idempotent-Replayed). */
  public record Answer(Map<String, Object> body, boolean replayed) {
  }

  /** A print in the answer and the journal. */
  public record PrintView(long id, int printNo, ReceiptKind kind, boolean copy, String language, long registerId,
      long employeeId, Long approvedByEmployeeId, Instant printedAt) {
  }

  // ---- print, at the till ----

  /**
   * POST /pos/carts/{id}/receipts {gift, language, columns}: 404 NOT_FOUND
   * (no such transaction in the till's store), 409 NOT_COMPLETED (param
   * status), 403 PERMISSION_DENIED for a copy without pos.receipt.reprint
   * and without an approval by an employee whose POS role gives it
   * (TillApprovals, §33.15 step 4f; recorded on the print). With an
   * Idempotency-Key, a retry answers the same print, recording nothing more;
   * the PIN is no part of the key's hash.
   */
  public Answer print(RequestContext rc, String deviceKey, long id, JsonNode body, String idempotencyHeader) {
    ReceiptForms.Print form = ReceiptForms.print(body);
    IdempotencyKey key = IdempotencyKey.fromHeader(rc.companyId(), rc.userId(), PRINT_SCOPE + "." + id,
        idempotencyHeader);
    String hash = Idempotency.hash(TillApprovals.withoutApproval(body));
    try {
      return print(rc, deviceKey, id, form, key, hash);
    } finally {
      if (form.approval() != null) {
        form.approval().wipe();
      }
    }
  }

  private Answer print(RequestContext rc, String deviceKey, long id, ReceiptForms.Print form, IdempotencyKey key,
      String hash) {
    return uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      int columns = columns(form, till);
      if (key != null) {
        var stored = idempotency.begin(uow, key, hash);
        if (stored.isPresent()) {
          StoredPrint print = findPrint.execute(uow, new FindReceiptPrintOperation.Input(rc.companyId(),
              Long.parseLong(stored.get()))).orElseThrow();
          LoadReceiptOperation.Output loaded = printable(uow, rc, till, id, false, form.kind());
          return new Answer(answer(uow, rc, loaded, view(print), till, columns), true);
        }
      }
      LoadReceiptOperation.Output loaded = printable(uow, rc, till, id, true, form.kind());
      ReceiptKind kind = loaded.source().status() == TransactionStatus.QUOTE ? ReceiptKind.QUOTE : form.kind();
      boolean copy = kind != ReceiptKind.QUOTE && loaded.prints().stream().anyMatch(p -> p.kind() == kind);
      Long approvedBy = copy ? approvals.requireOrApprove(uow, rc, till, REPRINT, form.approval()) : null;
      Language language = language(form, loaded.source());
      int printNo = loaded.prints().size() + 1;
      long employee = tills.employee(rc);
      Instant now = clock.instant();
      long printId = recordPrint.execute(uow, new RecordReceiptPrintOperation.Input(new NewPrint(rc.companyId(),
          id, printNo, kind, copy, language.code(), till.register().id(), employee, approvedBy, now,
          rc.userId()),
          rc.requestId()));
      if (key != null) {
        idempotency.complete(uow, key, String.valueOf(printId));
      }
      PrintView print = new PrintView(printId, printNo, kind, copy, language.code(), till.register().id(),
          employee, approvedBy, now);
      return new Answer(answer(uow, rc, loaded, print, till, columns), false);
    });
  }

  // ---- preview, in the back office ----

  /**
   * GET /pos/transactions/{id}/receipt?gift=&language=&columns=: any store's
   * completed transaction, marked "COPY", or a saved quote (its printout, no
   * copy), recorded nowhere. 404 NOT_FOUND, 409 NOT_COMPLETED.
   */
  public Map<String, Object> preview(RequestContext rc, long id, Function<String, String> query) {
    ReceiptForms.Print form = ReceiptForms.preview(query);
    return uowFactory.executeReadOnly(uow -> {
      LoadReceiptOperation.Output loaded = loadReceipt.execute(uow, new LoadReceiptOperation.Input(
          rc.companyId(), id, false)).orElseThrow(() -> notFound(id));
      requirePrintable(loaded.source(), form.kind());
      Language language = language(form, loaded.source());
      boolean quote = loaded.source().status() == TransactionStatus.QUOTE;
      Receipt receipt = receipt(uow, rc, loaded, quote ? ReceiptKind.QUOTE : form.kind(), !quote, language);
      Integer chosenColumns = form.columns();
      int columns = chosenColumns != null ? chosenColumns : ReceiptLayout.DEFAULT_COLUMNS;
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("receipt", receipt);
      out.put("layout", ReceiptLayout.of(receipt, labels(language), columns));
      out.put("prints", loaded.prints().stream().map(PosReceiptService::view).toList());
      return out;
    });
  }

  // ---- the journal, at the till ----

  /** A journal row as answered. */
  public record JournalView(long id, String receiptNo, TransactionStatus status, java.time.LocalDate businessDate,
      DrawerViews.Ref register, long sessionId, String sessionNo, Instant completedAt, Instant voidedAt,
      DrawerViews.EmployeeRef employee, String voidReasonCode, DrawerViews.EmployeeRef voidApprovedBy,
      PosCartService.CustomerRef customer, BigDecimal discountTotal, boolean discountsApproved, BigDecimal total,
      BigDecimal paidAmount, BigDecimal changeGiven, BigDecimal cashRounding, List<TenderView> tenders,
      Long invoiceId, Long registerEntryId, int prints) {
  }

  public record TenderView(String code, TenderKind kind, BigDecimal amount) {
  }

  /**
   * GET /pos/journal: the till's store's completed and voided transactions,
   * newest first: {data, cursor, complete}. Pass the cursor back for the next
   * page.
   */
  public Map<String, Object> journal(RequestContext rc, String deviceKey, Function<String, String> query) {
    ReceiptForms.Journal form = ReceiptForms.journal(query);
    return uowFactory.executeReadOnly(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      SearchJournalOperation.Output found = searchJournal.execute(uow, new JournalQuery(rc.companyId(),
          till.register().storeId(), form.registerId(), form.sessionId(), form.employeeId(), form.status(),
          form.from(), form.to(), form.receiptNo(), form.beforeId(), form.limit()));
      boolean complete = found.rows().size() <= form.limit();
      List<JournalRow> rows = complete ? found.rows() : found.rows().subList(0, form.limit());
      Set<Long> ids = new HashSet<>();
      rows.forEach(r -> {
        if (r.completedByEmployeeId() != null) {
          ids.add(r.completedByEmployeeId());
        }
        if (r.voidedByEmployeeId() != null) {
          ids.add(r.voidedByEmployeeId());
        }
        if (r.voidApprovedByEmployeeId() != null) {
          ids.add(r.voidApprovedByEmployeeId());
        }
      });
      Map<Long, Employee> employees = ids.isEmpty() ? Map.of() : staff.employees(uow, rc.companyId(), ids);
      Map<Long, List<TenderView>> tenders = new LinkedHashMap<>();
      for (JournalTender t : found.tenders()) {
        tenders.computeIfAbsent(t.transactionId(), k -> new ArrayList<>())
            .add(new TenderView(t.tenderCode(), t.kind(), DrawerViews.money(t.amount())));
      }
      List<JournalView> data = rows.stream().map(r -> new JournalView(r.id(), r.receiptNo(), r.status(),
          r.businessDate(), new DrawerViews.Ref(r.registerId(), r.registerCode(), null), r.sessionId(),
          r.registerCode() + "-" + r.sessionNo(), r.completedAt(), r.voidedAt(),
          DrawerViews.employee(employees, r.completedByEmployeeId() != null ? r.completedByEmployeeId()
              : r.voidedByEmployeeId()),
          r.voidReasonCode(), r.voidApprovedByEmployeeId() == null ? null
              : DrawerViews.employee(employees, r.voidApprovedByEmployeeId()),
          r.customerId() == null ? null
              : new PosCartService.CustomerRef(r.customerId(), r.customerNo(), r.customerName()),
          DrawerViews.money(r.discountTotal()), r.discountsApproved(), DrawerViews.money(r.total()), money(r.paidAmount()), money(r.changeGiven()), money(r.cashRounding()),
          tenders.getOrDefault(r.id(), List.of()), r.invoiceId(), r.registerEntryId(), r.prints())).toList();
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("data", data);
      out.put("cursor", data.isEmpty() ? null : String.valueOf(data.get(data.size() - 1).id()));
      out.put("complete", complete);
      return out;
    });
  }

  // ---- building ----

  /**
   * The transaction, completed and of the till's store, or a saved quote of
   * any store: 404 NOT_FOUND, 409 NOT_COMPLETED (a quote has no gift receipt).
   */
  private LoadReceiptOperation.Output printable(UnitOfWork uow, RequestContext rc, Till till, long id,
      boolean lock, ReceiptKind kind) {
    LoadReceiptOperation.Output loaded = loadReceipt.execute(uow, new LoadReceiptOperation.Input(rc.companyId(),
        id, lock)).filter(l -> l.source().storeId() == till.register().storeId()
            || l.source().status() == TransactionStatus.QUOTE)
        .orElseThrow(() -> notFound(id));
    requirePrintable(loaded.source(), kind);
    return loaded;
  }

  private static void requirePrintable(ReceiptSource s, ReceiptKind kind) {
    if (s.status() != TransactionStatus.COMPLETED && (s.status() != TransactionStatus.QUOTE
        || kind == ReceiptKind.GIFT)) {
      throw (ConflictException) new ConflictException("NOT_COMPLETED", "Transaction " + s.id() + " is "
          + s.status() + ": only a completed one has a receipt").param("status", s.status().name());
    }
  }

  private static ResourceNotFoundException notFound(long id) {
    return new ResourceNotFoundException("NOT_FOUND", "Transaction " + id + " not found");
  }

  /**
   * The print answer: {print, receipt, layout, printer, escpos}. printer is
   * where the till's bytes go (the workstation's queue or address), null
   * without one; escpos the whole job, base64. The job kicks the cash drawer
   * on an original receipt with a payment whose tender type opens the drawer
   * (cash and cheques unless changed), when a drawer is wired to the printer:
   * a copy or a gift receipt never opens it.
   */
  private Map<String, Object> answer(UnitOfWork uow, RequestContext rc, LoadReceiptOperation.Output loaded,
      PrintView print, Till till, int columns) {
    Language language = Language.fromCode(print.language()).orElse(Language.DEFAULT);
    Receipt receipt = receipt(uow, rc, loaded, print.kind(), print.copy(), language);
    ReceiptLayout.Layout layout = ReceiptLayout.of(receipt, labels(language), columns);
    boolean kick = till.workstation().cashDrawerWired() && print.kind() == ReceiptKind.RECEIPT && !print.copy()
        && loadPayments.execute(uow, new LoadPaymentsOperation.Input(rc.companyId(), loaded.source().id())).stream()
            .anyMatch(p -> p.status() == PaymentStatus.APPROVED && p.opensDrawer());
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("print", print);
    out.put("receipt", receipt);
    out.put("layout", layout);
    out.put("printer", till.workstation().receiptPrinter());
    out.put("escpos", ReceiptEscPos.of(layout, kick));
    return out;
  }

  private Receipt receipt(UnitOfWork uow, RequestContext rc, LoadReceiptOperation.Output loaded, ReceiptKind kind,
      boolean copy, Language language) {
    ReceiptSource s = loaded.source();
    boolean gift = kind == ReceiptKind.GIFT;
    boolean quote = kind == ReceiptKind.QUOTE;
    ReceiptLayout.Labels labels = labels(language);
    Long cashier = quote ? s.quotedByEmployeeId() : s.completedByEmployeeId();
    Set<Long> ids = new HashSet<>();
    if (cashier != null) {
      ids.add(cashier);
    }
    if (s.salesStaffId() != null) {
      ids.add(s.salesStaffId());
    }
    Map<Long, Employee> employees = ids.isEmpty() ? Map.of() : staff.employees(uow, rc.companyId(), ids);
    Receipt.Company company = companies.find(uow, rc.companyId())
        .map(h -> new Receipt.Company(h.name(), h.addressLines(), h.phone(), h.gstNumber(), h.qstNumber()))
        .orElse(null);

    List<Receipt.Line> lines = loaded.lines().stream().map(l -> line(l, gift, s.currencyCode())).toList();
    List<Receipt.Tax> taxes = new ArrayList<>();
    List<Receipt.Tender> tenders = new ArrayList<>();
    if (!gift) {
      String gst = company == null ? null : company.gstNumber();
      String qst = company == null ? null : company.qstNumber();
      tax(taxes, labels, "GST", gst, s.gstAmount());
      tax(taxes, labels, "HST", gst, s.hstAmount());
      tax(taxes, labels, "QST", qst, s.qstAmount());
      tax(taxes, labels, "PST", null, s.pstAmount());
      for (StoredPayment p : quote ? List.<StoredPayment>of()
          : loadPayments.execute(uow, new LoadPaymentsOperation.Input(rc.companyId(), s.id()))) {
        if (p.status() != PaymentStatus.APPROVED) {
          continue;
        }
        String detail = switch (p.kind()) {
          case CARD -> p.cardLast4() == null ? null : labels.get("card", Map.of("last4", p.cardLast4()));
          case CHEQUE -> p.reference() == null ? null : labels.get("cheque", Map.of("number", p.reference()));
          case ON_ACCOUNT -> p.reference() == null ? null
              : labels.get("purchaseOrder", Map.of("number", p.reference()));
          default -> null;
        };
        tenders.add(new Receipt.Tender(p.tenderCode(), p.tenderName(), p.kind(), DrawerViews.money(p.amount()),
            detail));
      }
    }
    Long sold = s.salesStaffId();
    Receipt.Person salesStaff = sold == null || Objects.equals(sold, cashier) ? null
        : person(employees.get(sold));
    Long customerId = quote ? s.customerId() : s.invoicedCustomerId();
    Receipt.Party customer = customerId == null || customerId == s.walkInCustomerId()
        ? null : new Receipt.Party(s.customerNo(), s.customerName());
    boolean fr = language == Language.FR;
    String header = firstText(fr ? s.headerFr() : s.headerEn(), fr ? s.headerEn() : s.headerFr());
    String footer = firstText(fr ? s.footerFr() : s.footerEn(), fr ? s.footerEn() : s.footerFr());
    boolean order = s.customerOrderNo() != null; // §33.15 step 9d1: nothing sold yet, nothing to bring back
    String returnPolicy = !quote && !order && s.returnDays() > 0
        ? labels.get("returnPolicy", Map.of("days", s.returnDays())) : null;
    String number = quote ? s.quoteNo() : s.receiptNo();
    Instant at = quote ? s.quotedAt() : s.completedAt();
    return new Receipt(number, kind, copy, language.code(), s.currencyCode(), company,
        new Receipt.Store(s.storeCode(), s.storeName(), s.storeAddress()), s.registerCode(),
        s.registerCode() + "-" + s.sessionNo(), quote ? s.quotedOn() : s.businessDate(),
        at == null ? null : LOCAL_TIME.format(at.atZone(rc.companyZone())),
        person(employees.get(cashier)), salesStaff, customer, lines,
        gift || s.orderDiscountTotal().signum() == 0 ? null : percent(s.discountPercent()),
        gift || s.orderDiscountTotal().signum() == 0 ? null : money(s.orderDiscountTotal()),
        gift ? null : money(s.subtotal()), taxes, gift ? null : money(s.total()), tenders,
        gift || quote ? null : money(s.paidAmount()), gift || quote ? null : money(s.changeGiven()),
        gift || quote ? null : money(s.cashRounding()), header, footer, returnPolicy,
        new Receipt.Barcode("CODE128", number), s.postVoidOf(),
        gift || quote || s.onAccountAmount() == null && s.accountPayment() == null ? null
            : new Receipt.Account(s.onAccountAmount() == null ? null : money(s.onAccountAmount()),
                s.accountDueDate(), money(s.accountBalance()),
                s.accountPayment() == null ? null : money(s.accountPayment())),
        gift || s.taxExemptionName() == null ? null
            : new Receipt.TaxExemption(s.taxExemptionName(), s.taxExemptionNumber(), s.taxExemptionHolder()),
        quote ? null : s.quoteNo(), order ? new Receipt.CustomerOrder(s.customerOrderNo(), s.fulfillment(),
            s.requestedDate(), s.fulfillment() == Fulfillment.DELIVERY ? s.deliveryAddress() : List.of(),
            s.orderPayment() != null, s.depositAmount() == null ? null : money(s.depositAmount()),
            s.depositAmount() == null ? null : money(s.depositsToDate()),
            s.depositAmount() == null ? null : money(s.orderTotal().subtract(s.depositsToDate())),
            s.pickupTotal() == null ? null : new Receipt.Pickup(money(s.pickupTotal()), money(s.depositApplied()),
                money(s.pickupTotal().subtract(s.depositApplied()))),
            !s.orderChange() ? null : new Receipt.Change(money(s.cancelledTotal()),
                s.depositRefund() == null || s.depositRefund().signum() == 0 ? null : money(s.depositRefund()),
                s.transferOrderNo(), s.transferAmount() == null ? null : money(s.transferAmount()),
                loaded.cancelledLines().stream().map(l -> line(l, gift, s.currencyCode())).toList())) : null);
  }

  private static void tax(List<Receipt.Tax> taxes, ReceiptLayout.Labels labels, String code, String number,
      BigDecimal amount) {
    if (amount != null && amount.signum() != 0) {
      taxes.add(new Receipt.Tax(code, labels.get("tax." + code), number, DrawerViews.money(amount)));
    }
  }

  private static Receipt.Person person(Employee e) {
    return e == null ? new Receipt.Person(null, "") : new Receipt.Person(e.employeeNo(), e.name());
  }

  private static String firstText(String a, String b) {
    return a != null && !a.isBlank() ? a.strip() : b != null && !b.isBlank() ? b.strip() : null;
  }

  private static BigDecimal money(BigDecimal amount) {
    return DrawerViews.money(amount == null ? BigDecimal.ZERO : amount);
  }

  /**
   * A receipt line: its amount before its own discount (quantity x unit
   * price, rounded), and what that discount took off: the amount less the
   * line after it (lineAmount + its share of the sale's discount).
   */
  private static Receipt.Line line(ReceiptLine l, boolean gift, String currencyCode) {
    if (gift) {
      return new Receipt.Line(l.lineNo(), l.productNo(), l.description(), l.quantity().stripTrailingZeros(),
          l.unitCode(), null, null, null, null, l.returnOf(), l.isReturn(), l.isPriceAdjustment(), l.priceDate(),
          l.otherUnit());
    }
    if (l.isReturn() || l.isPriceAdjustment()) {
      // a return: what it gives back, at the price paid (or without a receipt, the lowest); no discount
      // a price adjustment: the drop per unit held, what it gives back
      return new Receipt.Line(l.lineNo(), l.productNo(), l.description(), l.quantity().stripTrailingZeros(),
          l.unitCode(), money(l.unitPrice()), money(l.lineAmount()), null, null, l.returnOf(), l.isReturn(),
          l.isPriceAdjustment(), null, l.otherUnit());
    }
    BigDecimal gross = Money.of(l.unitPrice(), Currency.getInstance(currencyCode)).times(l.quantity())
        .rounded().amount();
    BigDecimal off = gross.subtract(l.lineAmount().add(l.orderDiscountAmount()));
    boolean discounted = off.signum() > 0;
    return new Receipt.Line(l.lineNo(), l.productNo(), l.description(), l.quantity().stripTrailingZeros(),
        l.unitCode(), money(l.unitPrice()), money(gross), discounted ? percent(l.discountPercent()) : null,
        discounted ? money(off) : null, null, false, false, l.priceDate(), l.otherUnit());
  }

  /** A discount's percentage as the receipt shows it ("10", "12.5"); null when given as an amount. */
  private static BigDecimal percent(BigDecimal p) {
    if (p == null) {
      return null;
    }
    BigDecimal stripped = p.stripTrailingZeros();
    return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
  }

  /** The request's language, else the customer's, else the company's. */
  private static Language language(ReceiptForms.Print form, ReceiptSource s) {
    if (form.language() != null) {
      return form.language();
    }
    return Language.fromCode(s.customerLanguage())
        .or(() -> Language.fromCode(s.companyLanguage())).orElse(Language.DEFAULT);
  }

  /** The request's width, else the workstation's printer's, else 48. */
  private static int columns(ReceiptForms.Print form, Till till) {
    if (form.columns() != null) {
      return form.columns();
    }
    Integer printer = till.workstation().receiptColumns();
    return printer != null ? printer : ReceiptLayout.DEFAULT_COLUMNS;
  }

  private ReceiptLayout.Labels labels(Language language) {
    return (key, params) -> messages.text(language, "receipt." + key, params).orElse(key);
  }

  private static PrintView view(StoredPrint p) {
    return new PrintView(p.id(), p.printNo(), p.kind(), p.isCopy(), p.language(), p.registerId(), p.employeeId(),
        p.approvedByEmployeeId(), p.createdAt());
  }
}
