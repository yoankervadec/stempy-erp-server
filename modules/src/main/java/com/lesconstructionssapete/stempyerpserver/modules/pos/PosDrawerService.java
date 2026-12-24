package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi.ReceiptPrinter;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.JournalEntryRequest;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.DrawerState;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.MovementView;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Report;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.StoredCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.CountedTender;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.SessionAccounts;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredMovement;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredSession;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.TillRegister;
import com.lesconstructionssapete.stempyerpserver.modules.pos.TillService.Till;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ChangeCartStatusOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.CloseSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindCartOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindLastClosedSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindMovementOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LinkJournalEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCountedTendersOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadSessionAccountsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadSessionSalesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadSessionOperation.SessionData;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.OpenSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordCashMovementOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordDrawerKickOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Reason;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.Idempotency;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR of the drawer sessions (docs/ARCHITECTURE.md §33.3, §33.15
 * step 4b): the till's register, opening its drawer with a float, cash
 * movements, the X report, the blind-count close and its Z report, and the
 * journal entries they post (§33.13). The caller (PosDrawerController)
 * checked the permission.
 *
 * Every till route works on the register of the request's workstation (its
 * X-Device-Key, which the AuthFilter matched to the POS session), with the
 * POS session's employee: 403 POS_SESSION_REQUIRED without one, 409
 * NOT_A_REGISTER when no register stands on the workstation.
 *
 * Dates: entries are dated the company's today (RequestContext.today), not a
 * chosen work date: a till posts the day it is.
 */
public class PosDrawerService {

  /** The idempotency scope of the cash movements. */
  static final String MOVEMENT_SCOPE = "pos.cash-movement";

  private final UnitOfWorkFactory uowFactory;
  private final TillService tills;
  private final LoadSessionSalesOperation loadSales;
  private final GeneralLedgerApi generalLedger;
  private final PricingApi pricing;
  private final StaffApi staff;
  private final TillApprovals approvals;
  private final Idempotency idempotency;
  private final CompanyHeaders companies;
  private final Messages messages;
  private final Clock clock;
  private final FindLastClosedSessionOperation findLastClosed;
  private final OpenSessionOperation openSession;
  private final RecordCashMovementOperation recordMovement;
  private final LinkJournalEntryOperation linkEntry;
  private final LoadCountedTendersOperation loadCountedTenders;
  private final LoadSessionAccountsOperation loadAccounts;
  private final CloseSessionOperation closeSession;
  private final LoadSessionOperation loadSession;
  private final FindMovementOperation findMovement;
  private final FindCartOperation findCart;
  private final ChangeCartStatusOperation changeCartStatus;
  private final RecordDrawerKickOperation recordKick;

  public PosDrawerService(UnitOfWorkFactory uowFactory, TillService tills, GeneralLedgerApi generalLedger,
      PricingApi pricing, StaffApi staff, CompanyHeaders companies, Messages messages, Idempotency idempotency,
      Clock clock,
      FindLastClosedSessionOperation findLastClosed,
      OpenSessionOperation openSession, RecordCashMovementOperation recordMovement,
      LinkJournalEntryOperation linkEntry, LoadCountedTendersOperation loadCountedTenders,
      LoadSessionAccountsOperation loadAccounts, CloseSessionOperation closeSession,
      LoadSessionOperation loadSession, FindMovementOperation findMovement, FindCartOperation findCart,
      ChangeCartStatusOperation changeCartStatus, LoadSessionSalesOperation loadSales, RecordDrawerKickOperation recordKick,
      TillApprovals approvals) {
    this.uowFactory = uowFactory;
    this.approvals = approvals;
    this.loadSales = loadSales;
    this.tills = tills;
    this.generalLedger = generalLedger;
    this.pricing = pricing;
    this.staff = staff;
    this.companies = companies;
    this.messages = messages;
    this.recordKick = recordKick;
    this.idempotency = idempotency;
    this.clock = clock;
    this.findLastClosed = findLastClosed;
    this.openSession = openSession;
    this.recordMovement = recordMovement;
    this.linkEntry = linkEntry;
    this.loadCountedTenders = loadCountedTenders;
    this.loadAccounts = loadAccounts;
    this.closeSession = closeSession;
    this.loadSession = loadSession;
    this.findMovement = findMovement;
    this.findCart = findCart;
    this.changeCartStatus = changeCartStatus;
  }

  /**
   * A movement and whether it replays an earlier request with the same
   * Idempotency-Key.
   */
  record Recorded(Printed<MovementView> movement, boolean replayed) {
  }

  /** An answer with what the till's printer takes for it, side by side in the JSON. */
  record Printed<T>(@JsonUnwrapped T answer, @JsonUnwrapped Print print) {
  }

  /**
   * What goes to the till's printer, as a receipt's (§33.14).
   *
   * @param layout  the slip, to preview it; null when the job only opens the drawer
   * @param printer the workstation's receipt printer; null without one
   * @param escpos  the job, base64; null when there is nothing to send (no slip, no drawer wired)
   */
  record Print(ReceiptLayout.Layout layout, ReceiptPrinter printer, String escpos) {
  }

  // ---- the till ----

  /**
   * GET /pos/drawer: the till's register, its open session if any, the float the
   * last one left.
   */
  DrawerState state(RequestContext rc, String deviceKey) {
    return uowFactory.execute(uow -> {
      Till till = till(uow, rc, deviceKey, false);
      return state(uow, rc, till, tills.findOpenSession(uow, rc, till.register(), false), List.of());
    });
  }

  /**
   * POST /pos/drawer/open {openingFloat}: opens the register's drawer. The
   * register and its store must be enabled and the workstation at the
   * store's site (409 REGISTER_DISABLED, STORE_DISABLED,
   * WORKSTATION_OF_ANOTHER_STORE: what 4a checked only when the register was
   * saved), with no session open (409 SESSION_ALREADY_OPEN). A register
   * without a cash drawer opens with no float (422 openingFloat:
   * NO_CASH_DRAWER). A float other than what the last session left posts the
   * difference between the till and the safe. A drawer the workstation
   * doesn't drive is a warning (CASH_DRAWER_NOT_WIRED); one it drives opens,
   * to put the float in (escpos).
   */
  Printed<DrawerState> open(RequestContext rc, String deviceKey, JsonNode body) {
    DrawerForms.Open form = DrawerForms.open(body);
    return uowFactory.execute(uow -> {
      Till till = till(uow, rc, deviceKey, true);
      TillRegister register = till.register();
      if (!register.isEnabled()) {
        throw new ConflictException("REGISTER_DISABLED", "Register " + register.code() + " is disabled");
      }
      if (!register.storeIsEnabled()) {
        throw new ConflictException("STORE_DISABLED", "Store " + register.storeCode() + " is disabled");
      }
      if (till.workstation().siteId() == null || till.workstation().siteId() != register.storeSiteId()) {
        throw (ConflictException) new ConflictException("WORKSTATION_OF_ANOTHER_STORE", "Workstation "
            + till.workstation().code() + " isn't at this register's store")
            .param("code", till.workstation().code());
      }
      if (tills.findOpenSession(uow, rc, register, false)
          .isPresent()) {
        throw new ConflictException("SESSION_ALREADY_OPEN", "Register " + register.code()
            + " already has an open drawer session: close it first");
      }
      BigDecimal openingFloat = form.openingFloat() == null ? zero() : form.openingFloat().amount();
      if (!register.hasCashDrawer() && openingFloat.signum() != 0) {
        Validation.check().add("openingFloat", "NO_CASH_DRAWER", "this register takes no cash").throwIfInvalid();
      }
      BigDecimal left = register.hasCashDrawer() ? findLastClosed.execute(uow,
          new FindLastClosedSessionOperation.Input(rc.companyId(), register.id()))
          .map(StoredSession::closingFloat).filter(f -> f != null).orElse(zero()) : zero();
      BigDecimal fromSafe = openingFloat.subtract(left);
      SessionAccounts accounts = loadAccounts.execute(uow, new LoadSessionAccountsOperation.Input(rc.companyId()));
      if (fromSafe.signum() != 0) {
        requireAccounts(register, accounts, true, false);
      }
      Instant now = clock.instant();
      var opened = openSession.execute(uow, new OpenSessionOperation.Input(rc.companyId(), register.id(),
          till.workstation().id(), rc.today(), now, employee(rc), openingFloat,
          form.openingFloat() == null || form.openingFloat().denominations() == null ? null
              : form.openingFloat().denominations().toString(),
          fromSafe, rc.userId()));
      String sessionNo = SessionJournal.sessionNo(register.code(), opened.sessionNo());
      Optional<JournalEntryRequest> entry = SessionJournal.opening(rc.today(), opened.id(), sessionNo, fromSafe,
          Objects.requireNonNullElse(register.cashAccountId(), 0L), accounts.safeAccountId());
      if (entry.isPresent()) {
        long entryId = post(uow, rc, register, entry.get());
        linkEntry.execute(uow, new LinkJournalEntryOperation.Input(rc.companyId(),
            LinkJournalEntryOperation.Target.SESSION_OPENING, opened.id(), entryId));
      }
      List<FieldError> warnings = new ArrayList<>();
      if (register.hasCashDrawer() && !till.workstation().cashDrawerWired()) {
        warnings.add(new FieldError("register", "CASH_DRAWER_NOT_WIRED", "workstation "
            + till.workstation().code() + " has no cash drawer set up: open it by hand",
            Validation.params("code", till.workstation().code())));
      }
      return new Printed<>(state(uow, rc, till, tills.findOpenSession(uow, rc, register, false), warnings),
          kick(till));
    });
  }

  /**
   * POST /pos/drawer/drops, /paid-ins, /paid-outs, /no-sales: a movement of
   * the open session (409 NO_OPEN_SESSION), on a register with a drawer (409
   * NO_CASH_DRAWER). A paid in, a paid out and a no sale name an enabled reason
   * code of their kind (422 reasonCode: UNKNOWN_REASON_CODE); the first two
   * post to the reason's account (§33.15 step 9h), all of it on reasonCode:
   * REASON_WITHOUT_ACCOUNT, HEADING_ACCOUNT, ACCOUNT_DISABLED, TILL_ACCOUNT.
   * Each but a no sale posts its entry at once. The answer has the print: the
   * drawer's kick, and a slip to sign but for a no sale. With an
   * Idempotency-Key, a retry of the same request answers the first movement
   * and its print instead of a second one.
   * A paid out needs pos.cash.paidOut and a no sale pos.cash.noSale, or an
   * approval by an employee whose POS role gives it (TillApprovals, §33.15
   * step 4f), recorded on the movement; the PIN is no part of the key's hash.
   */
  Recorded movement(RequestContext rc, String deviceKey, CashMovementKind kind, JsonNode body,
      String idempotencyHeader) {
    DrawerForms.Movement form = DrawerForms.movement(body, kind);
    IdempotencyKey key = IdempotencyKey.fromHeader(rc.companyId(), rc.userId(), MOVEMENT_SCOPE + "." + kind.name(),
        idempotencyHeader);
    String hash = Idempotency.hash(TillApprovals.withoutApproval(body));
    try {
      return movement(rc, deviceKey, kind, form, key, hash);
    } finally {
      if (form.approval() != null) {
        form.approval().wipe();
      }
    }
  }

  private Recorded movement(RequestContext rc, String deviceKey, CashMovementKind kind, DrawerForms.Movement form,
      IdempotencyKey key, String hash) {
    return uowFactory.execute(uow -> {
      Till till = till(uow, rc, deviceKey, false);
      if (key != null) {
        Optional<String> done = idempotency.begin(uow, key, hash);
        if (done.isPresent()) {
          return new Recorded(printed(uow, rc, till, movementView(uow, rc, Long.parseLong(done.get()))), true);
        }
      }
      Long approvedBy = switch (kind) {
        case PAID_OUT -> approvals.requireOrApprove(uow, rc, till, PosDrawerController.PAID_OUT, form.approval());
        case NO_SALE -> approvals.requireOrApprove(uow, rc, till, PosDrawerController.NO_SALE, form.approval());
        default -> null;
      };
      TillRegister register = till.register();
      StoredSession session = openSession(uow, rc, register, true);
      if (!register.hasCashDrawer()) {
        throw new ConflictException("NO_CASH_DRAWER", "Register " + register.code() + " has no cash drawer");
      }
      Validation v = Validation.check();
      Long reasonAccount = null;
      if (kind != CashMovementKind.DROP) {
        ReasonKind wanted = ReasonKind.valueOf(kind.name());
        Reason reason = pricing.reasons(uow, rc.companyId(), Set.of(form.reasonCode())).get(form.reasonCode());
        if (reason == null || !reason.isEnabled() || reason.kind() != wanted) {
          v.add("reasonCode", "UNKNOWN_REASON_CODE", "no enabled " + wanted + " reason code " + form.reasonCode(),
              Validation.params("code", form.reasonCode(), "kind", wanted.name()));
        } else if (kind != CashMovementKind.NO_SALE) {
          reasonAccount = reason.glAccountId();
          if (reasonAccount == null) {
            v.add("reasonCode", "REASON_WITHOUT_ACCOUNT", "reason code " + reason.code()
                + " has no account to post to: set it in the back office", Validation.params("code", reason.code()));
          } else if (reasonAccount.equals(register.cashAccountId())) {
            v.add("reasonCode", "TILL_ACCOUNT", "its account is the register's till account");
          } else {
            PosAccounts.checkPostable(generalLedger, uow, rc.companyId(), "reasonCode", reasonAccount, true, v);
          }
        }
      }
      v.throwIfInvalid();
      SessionAccounts accounts = loadAccounts.execute(uow, new LoadSessionAccountsOperation.Input(rc.companyId()));
      if (kind != CashMovementKind.NO_SALE) {
        requireAccounts(register, accounts, kind == CashMovementKind.DROP, false);
      }
      StoredMovement movement = recordMovement.execute(uow, new RecordCashMovementOperation.Input(rc.companyId(),
          session.id(), kind, kind == CashMovementKind.NO_SALE ? zero() : form.amount(), reasonAccount,
          form.reasonCode(), form.note(), employee(rc), approvedBy, clock.instant(), rc.userId()));
      String no = SessionJournal.movementNo(SessionJournal.sessionNo(register.code(), session.sessionNo()),
          movement.movementNo());
      Optional<JournalEntryRequest> entry = SessionJournal.movement(rc.today(), movement.id(), no, kind,
          movement.amount(), Objects.requireNonNullElse(register.cashAccountId(), 0L),
          kind == CashMovementKind.DROP ? accounts.safeAccountId() : reasonAccount);
      if (entry.isPresent()) {
        long entryId = post(uow, rc, register, entry.get());
        linkEntry.execute(uow, new LinkJournalEntryOperation.Input(rc.companyId(),
            LinkJournalEntryOperation.Target.CASH_MOVEMENT, movement.id(), entryId));
      }
      if (key != null) {
        idempotency.complete(uow, key, String.valueOf(movement.id()));
      }
      return new Recorded(printed(uow, rc, till, movementView(uow, rc, movement.id())), false);
    });
  }

  /**
   * GET /pos/drawer/movements: the open session's movements, oldest first (409
   * NO_OPEN_SESSION). For any cashier: nothing is expected or added up, so the
   * count stays blind.
   */
  List<MovementView> movements(RequestContext rc, String deviceKey) {
    return uowFactory.executeReadOnly(uow -> {
      TillRegister register = till(uow, rc, deviceKey, false).register();
      StoredSession session = openSession(uow, rc, register, false);
      List<StoredMovement> stored = movements(uow, rc, session);
      Set<Long> ids = new HashSet<>();
      stored.forEach(m -> {
        ids.add(m.employeeId());
        if (m.approvedByEmployeeId() != null) {
          ids.add(m.approvedByEmployeeId());
        }
      });
      Map<Long, Employee> employees = staff.employees(uow, rc.companyId(), ids);
      return stored.stream().map(m -> DrawerViews.movement(m, session, register, employees)).toList();
    });
  }

  /**
   * GET /pos/drawer/x-report: the open session so far (409 NO_OPEN_SESSION).
   * Changes nothing. With its print.
   */
  Printed<Report> xReport(RequestContext rc, String deviceKey) {
    return uowFactory.execute(uow -> {
      Till till = till(uow, rc, deviceKey, false);
      return printed(uow, rc, till, report(uow, rc, openSession(uow, rc, till.register(), false).id()));
    });
  }

  /**
   * POST /pos/drawer/close/kick: opens the drawer to count it before the
   * close (409 NO_OPEN_SESSION, NO_CASH_DRAWER). Recorded in the session's
   * history when the workstation drives the drawer; escpos is null when it
   * doesn't, the drawer being opened by hand.
   */
  Print kickForCount(RequestContext rc, String deviceKey) {
    return uowFactory.execute(uow -> {
      Till till = till(uow, rc, deviceKey, false);
      TillRegister register = till.register();
      StoredSession session = openSession(uow, rc, register, false);
      if (!register.hasCashDrawer()) {
        throw new ConflictException("NO_CASH_DRAWER", "Register " + register.code() + " has no cash drawer");
      }
      Print kick = kick(till);
      if (kick.escpos() != null) {
        recordKick.execute(uow, new RecordDrawerKickOperation.Input(rc.companyId(), session.id(), employee(rc),
            clock.instant(), rc.userId(), rc.requestId()));
      }
      return kick;
    });
  }

  /**
   * POST /pos/drawer/close {counts, closingFloat}: the blind count, then the
   * Z report and its print. One count per enabled counted tender type, cash only with a
   * drawer (422 counts: COUNT_MISSING, counts[i].tenderTypeId: NOT_COUNTED);
   * closingFloat, what stays in the drawer, is required with a drawer and at
   * most the cash counted (MORE_THAN_COUNTED). Posts each tender's over or
   * short, and the cash counted less the closing float from the till to the
   * safe; a closed session never reopens. The register's open cart must be
   * completed, suspended or voided first (409 OPEN_CART, param id); an open
   * cart without lines is voided by the close.
   */
  Printed<Report> close(RequestContext rc, String deviceKey, JsonNode body) {
    DrawerForms.Close form = DrawerForms.close(body);
    return uowFactory.execute(uow -> {
      Till till = till(uow, rc, deviceKey, false);
      TillRegister register = till.register();
      StoredSession session = openSession(uow, rc, register, true);
      closeCart(uow, rc, register);
      List<CountedTender> tenders = loadCountedTenders.execute(uow,
          new LoadCountedTendersOperation.Input(rc.companyId())).stream()
          .filter(t -> t.kind() != TenderKind.CASH || register.hasCashDrawer()).toList();
      Map<Long, CountedTender> byId = new LinkedHashMap<>();
      tenders.forEach(t -> byId.put(t.id(), t));

      Validation v = Validation.check();
      Map<Long, DrawerForms.Count> counted = new HashMap<>();
      for (int i = 0; i < form.counts().size(); i++) {
        DrawerForms.CountedTender c = form.counts().get(i);
        if (!byId.containsKey(c.tenderTypeId())) {
          v.add("counts[" + i + "].tenderTypeId", "NOT_COUNTED",
              "isn't an enabled tender type counted at this register's close");
        } else {
          counted.put(c.tenderTypeId(), c.count());
        }
      }
      List<String> missing = tenders.stream().filter(t -> !counted.containsKey(t.id())).map(CountedTender::code)
          .toList();
      if (!missing.isEmpty() && v.isValid()) {
        v.add("counts", "COUNT_MISSING", "count every tender type: " + String.join(", ", missing),
            Validation.params("codes", missing));
      }
      DrawerViews.Takings takings = takings(uow, rc, session.id());
      BigDecimal expectedCash = DrawerViews.expectedCash(session.openingFloat(), movements(uow, rc, session),
          takings);
      BigDecimal cashCounted = zero();
      for (CountedTender t : tenders) {
        if (t.kind() == TenderKind.CASH && counted.containsKey(t.id())) {
          cashCounted = cashCounted.add(counted.get(t.id()).amount());
        }
      }
      BigDecimal closingFloat = form.closingFloat();
      if (register.hasCashDrawer()) {
        if (closingFloat == null) {
          v.add("closingFloat", "REQUIRED", "is required: the cash left in the drawer for the next session");
        } else if (v.isValid() && closingFloat.compareTo(cashCounted) > 0) {
          v.add("closingFloat", "MORE_THAN_COUNTED", "is more than the cash counted");
        }
      } else if (closingFloat != null && closingFloat.signum() != 0) {
        v.add("closingFloat", "NO_CASH_DRAWER", "this register takes no cash");
      }
      v.throwIfInvalid();

      // expected per tender: the cash on the first cash tender type; each other what the completed carts took
      // in it
      List<CloseSessionOperation.Count> counts = new ArrayList<>();
      List<SessionJournal.Difference> differences = new ArrayList<>();
      boolean cashTaken = false;
      for (CountedTender t : tenders) {
        BigDecimal expected = t.kind() == TenderKind.CASH ? zero() : takings.of(t.id());
        if (t.kind() == TenderKind.CASH && !cashTaken) {
          expected = expectedCash;
          cashTaken = true;
        }
        DrawerForms.Count c = counted.get(t.id());
        BigDecimal overShort = c.amount().subtract(expected);
        counts.add(new CloseSessionOperation.Count(t.id(), expected, c.amount(), overShort,
            c.denominations() == null ? null : c.denominations().toString()));
        if (overShort.signum() != 0) {
          Long account = t.kind() == TenderKind.CASH ? register.cashAccountId() : t.glAccountId();
          differences.add(new SessionJournal.Difference(account == null ? 0 : account, t.code(), overShort));
        }
      }
      BigDecimal toSafe = register.hasCashDrawer() ? cashCounted.subtract(closingFloat) : zero();
      SessionAccounts accounts = loadAccounts.execute(uow, new LoadSessionAccountsOperation.Input(rc.companyId()));
      if (!differences.isEmpty() || toSafe.signum() > 0) {
        requireAccounts(register, accounts, toSafe.signum() > 0, !differences.isEmpty());
      }
      String sessionNo = SessionJournal.sessionNo(register.code(), session.sessionNo());
      Long entryId = SessionJournal.closing(rc.today(), session.id(), sessionNo, differences,
          accounts.overShortAccountId(), toSafe, register.cashAccountId(), accounts.safeAccountId())
          .map(e -> post(uow, rc, register, e)).orElse(null);
      boolean cash = register.hasCashDrawer();
      closeSession.execute(uow, new CloseSessionOperation.Input(rc.companyId(), session.id(), clock.instant(),
          employee(rc), counts, cash ? expectedCash : null, cash ? cashCounted : null,
          cash ? cashCounted.subtract(expectedCash) : null, cash ? closingFloat : null, entryId, rc.userId()));
      return printed(uow, rc, till, report(uow, rc, session.id()));
    });
  }

  /**
   * GET /pos/drawer/last-report: the register's last Z report and its print, to print again
   * (404 NO_CLOSED_SESSION).
   */
  Printed<Report> lastReport(RequestContext rc, String deviceKey) {
    return uowFactory.execute(uow -> {
      Till till = till(uow, rc, deviceKey, false);
      StoredSession last = findLastClosed.execute(uow, new FindLastClosedSessionOperation.Input(rc.companyId(),
          till.register().id())).orElseThrow(
              () -> new ResourceNotFoundException("NO_CLOSED_SESSION",
                  "This register has no closed session yet"));
      return printed(uow, rc, till, report(uow, rc, last.id()));
    });
  }

  // ---- the back office ----

  /**
   * GET /pos/sessions/{id}/report: any session's X or Z report (404 NOT_FOUND).
   */
  Report report(RequestContext rc, long sessionId) {
    return uowFactory.executeReadOnly(uow -> report(uow, rc, sessionId));
  }

  // ---- the prints ----

  /** The job that only opens the drawer: none without a drawer on the register, or wired to the workstation. */
  private static Print kick(Till till) {
    return new Print(null, till.workstation().receiptPrinter(), opensDrawer(till) ? ReceiptEscPos.kick() : null);
  }

  private static boolean opensDrawer(Till till) {
    return till.register().hasCashDrawer() && till.workstation().cashDrawerWired();
  }

  /** A movement with its print: the kick, and a slip to sign but for a no sale. */
  private Printed<MovementView> printed(UnitOfWork uow, RequestContext rc, Till till, MovementView m) {
    if (m.kind() == CashMovementKind.NO_SALE) {
      return new Printed<>(m, kick(till));
    }
    String reason = null;
    if (m.reasonCode() != null) {
      Reason r = pricing.reasons(uow, rc.companyId(), Set.of(m.reasonCode())).get(m.reasonCode());
      reason = r == null ? m.reasonCode() : r.name();
    }
    return new Printed<>(m, print(till, DrawerSlips.movement(m, DrawerViews.register(till.register()),
        DrawerViews.store(till.register()), reason, paper(uow, rc, till)), opensDrawer(till)));
  }

  /** A report with its print; it never opens the drawer. */
  private Printed<Report> printed(UnitOfWork uow, RequestContext rc, Till till, Report report) {
    return new Printed<>(report, print(till, DrawerSlips.report(report, clock.instant(), paper(uow, rc, till)),
        false));
  }

  private static Print print(Till till, ReceiptLayout.Layout layout, boolean kick) {
    return new Print(layout, till.workstation().receiptPrinter(), ReceiptEscPos.of(layout, kick));
  }

  /** In the request's language, as wide as the workstation's printer. */
  private DrawerSlips.Paper paper(UnitOfWork uow, RequestContext rc, Till till) {
    Language language = rc.language();
    Integer columns = till.workstation().receiptColumns();
    return new DrawerSlips.Paper(companies.find(uow, rc.companyId()).map(CompanyHeaders.Header::name).orElse(null),
        rc.companyZone(), (key, params) -> messages.text(language, "slip." + key, params).orElse(key),
        ",".equals(ReceiptLayout.decimalMark(language.code())),
        columns != null ? columns : ReceiptLayout.DEFAULT_COLUMNS);
  }

  // ---- helpers ----

  /**
   * The register's open cart: one with lines stops the close, an empty one is
   * dropped (§33.3).
   */
  private void closeCart(UnitOfWork uow, RequestContext rc, TillRegister register) {
    Optional<StoredCart> open = findCart.execute(uow, FindCartOperation.Input.openOn(rc.companyId(),
        register.id(), true));
    if (open.isEmpty()) {
      return;
    }
    if (open.get().lines() > 0) {
      throw (ConflictException) new ConflictException("OPEN_CART", "Register " + register.code()
          + " has an open cart: complete, suspend or void it first").param("id", open.get().id());
    }
    changeCartStatus.execute(uow, new ChangeCartStatusOperation.Input(rc.companyId(), open.get(),
        ChangeCartStatusOperation.Change.VOID, null, null, employee(rc), null, null, null, clock.instant(),
        rc.userId(), rc.requestId()));
  }

  private Till till(UnitOfWork uow, RequestContext rc, String deviceKey, boolean lock) {
    return tills.till(uow, rc, deviceKey, lock);
  }

  private long employee(RequestContext rc) {
    return tills.employee(rc);
  }
  /** Posts a session's entry with the store's dimension on its lines (§33.2); its id. */
  private long post(UnitOfWork uow, RequestContext rc, TillRegister register, JournalEntryRequest entry) {
    return generalLedger.post(uow, rc, CheckoutJournal.tagged(entry, tills.storeDimensions(uow, rc, register))).id();
  }


  private StoredSession openSession(UnitOfWork uow, RequestContext rc, TillRegister register, boolean lock) {
    return tills.openSession(uow, rc, register, lock);
  }

  private List<StoredMovement> movements(UnitOfWork uow, RequestContext rc, StoredSession session) {
    return loadSession.execute(uow, new LoadSessionOperation.Input(rc.companyId(), session.id())).orElseThrow()
        .movements();
  }

  /**
   * 409 POS_SETUP_INCOMPLETE (param missing) when an account these postings need
   * isn't set.
   */
  private static void requireAccounts(TillRegister register, SessionAccounts accounts, boolean safe,
      boolean overShort) {
    List<String> missing = new ArrayList<>();
    if (register.cashAccountId() == null) {
      missing.add("cashAccountId");
    }
    if (safe && accounts.safeAccountId() == null) {
      missing.add("safeAccountId");
    }
    if (overShort && accounts.overShortAccountId() == null) {
      missing.add("overShortAccountId");
    }
    if (!missing.isEmpty()) {
      throw (ConflictException) new ConflictException("POS_SETUP_INCOMPLETE",
          "The POS setup or the register lacks the accounts this posts to: " + String.join(", ", missing))
          .param("missing", List.copyOf(missing));
    }
  }

  private DrawerState state(UnitOfWork uow, RequestContext rc, Till till, Optional<StoredSession> open,
      List<FieldError> warnings) {
    TillRegister register = till.register();
    BigDecimal left = register.hasCashDrawer() ? findLastClosed.execute(uow,
        new FindLastClosedSessionOperation.Input(rc.companyId(), register.id()))
        .map(StoredSession::closingFloat).filter(f -> f != null).map(DrawerViews::money).orElse(zero()) : null;
    Map<Long, Employee> employees = open.isEmpty() ? Map.of()
        : staff.employees(uow, rc.companyId(), Set.of(open.get().openedByEmployeeId()));
    return new DrawerState(DrawerViews.register(register), register.hasCashDrawer(), DrawerViews.store(register),
        open.map(s -> DrawerViews.summary(s, register, employees)).orElse(null), left, List.copyOf(warnings));
  }

  private MovementView movementView(UnitOfWork uow, RequestContext rc, long movementId) {
    StoredMovement m = findMovement.execute(uow, new FindMovementOperation.Input(rc.companyId(), movementId))
        .orElseThrow();
    SessionData d = loadSession.execute(uow, new LoadSessionOperation.Input(rc.companyId(), m.sessionId()))
        .orElseThrow();
    Set<Long> ids = new HashSet<>(Set.of(m.employeeId()));
    if (m.approvedByEmployeeId() != null) {
      ids.add(m.approvedByEmployeeId());
    }
    return DrawerViews.movement(m, d.session(), d.register(), staff.employees(uow, rc.companyId(), ids));
  }

  private Report report(UnitOfWork uow, RequestContext rc, long sessionId) {
    SessionData d = loadSession.execute(uow, new LoadSessionOperation.Input(rc.companyId(), sessionId))
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Session not found"));
    Set<Long> ids = new HashSet<>();
    ids.add(d.session().openedByEmployeeId());
    if (d.session().closedByEmployeeId() != null) {
      ids.add(d.session().closedByEmployeeId());
    }
    d.movements().forEach(m -> {
      ids.add(m.employeeId());
      if (m.approvedByEmployeeId() != null) {
        ids.add(m.approvedByEmployeeId());
      }
    });
    return DrawerViews.report(d.session(), d.register(), d.movements(), d.counts(), d.tenders(),
        takings(uow, rc, sessionId), staff.employees(uow, rc.companyId(), ids));
  }

  /** What the session's completed carts took (§33.15 step 4d). */
  private DrawerViews.Takings takings(UnitOfWork uow, RequestContext rc, long sessionId) {
    var loaded = loadSales.execute(uow, new LoadSessionSalesOperation.Input(rc.companyId(), sessionId));
    return DrawerViews.takings(loaded.sales(), loaded.byTender());
  }

  private static BigDecimal zero() {
    return BigDecimal.ZERO.setScale(2);
  }
}
