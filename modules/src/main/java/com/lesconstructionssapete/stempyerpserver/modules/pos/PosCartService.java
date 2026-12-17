package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CodeMatch;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pos.CartLimits.CartState;
import com.lesconstructionssapete.stempyerpserver.modules.pos.CartLimits.Subject;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.CartLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.StoredCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.SuspendedCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.OriginalLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.ReturnLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.TillService.Till;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ChangeCartStatusOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ChangeCartStatusOperation.Change;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindCartOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCartLimitStateOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ListSuspendedCartsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindReturnDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCartLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadPaymentsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadReturnLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadReturnOriginalsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.SetCartApproversOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Limits;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Reason;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ErpException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.Idempotency;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints.Saved;
import com.lesconstructionssapete.stempyerpserver.platform.web.ErrorLocalizer;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR of the cart at the till (docs/ARCHITECTURE.md §33.4, §33.15
 * step 4c): start one, scan into it, change it, suspend it, resume a
 * suspended one, void one. Every route works at the request's till
 * (TillService): the register of its workstation, the POS session's
 * employee. A register has at most one OPEN cart, which only that register
 * changes; a SUSPENDED one waits for any register of its store. The cart is
 * a document (CartCalculationService computes it): its writes go through
 * DocumentEndpoints, so they are versioned, validated and audited as any
 * document's. The caller (PosCartController) checked pos.sale.make.
 *
 * Discounts and price overrides (§32.5) are the cart's own fields; after
 * every save, what they ask is checked against the cashier's POS role's
 * limits (CartLimits, §33.15 step 4f): what grew beyond them is 422
 * APPROVAL_REQUIRED on its field, unless the request carries an approval
 * whose approver's limits cover it (TillApprovals). The transaction rolls
 * back with the refusal, so nothing above the limits is ever stored.
 *
 * <p>
 * Answers: {"cart": the document as GET shows it, "checkout": its payments
 * and what they come to (CheckoutViews, §33.15 step 4d), "warnings": [...]},
 * the warnings being the last calculation's (none on a read).
 *
 * <p>
 * Returns (§33.10, §33.15 step 5a) are RETURN lines (CartReturns): a line
 * added, or one whose quantity grows, needs pos.return.make, and
 * pos.return.late when its receipt's business date is more than the store's
 * return days before the session's; what the cashier lacks, an approval by
 * one employee holding it all gives (recorded on the line, audited). A cart with an
 * approved payment no longer changes (409 CART_HAS_PAYMENTS): its total is
 * what was paid; void the payments first.
 */
public class PosCartService {

  /** Taking goods back on a receipt (§33.10). */
  public static final String RETURN = "pos.return.make";
  /** Taking goods back after the store's return days. */
  public static final String RETURN_LATE = "pos.return.late";
  /** Voiding a cart with lines; an empty one is dropped with pos.sale.make. */
  public static final String VOID = "pos.transaction.void";
  static final String SCAN_SCOPE = "pos.cart.scans";

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private static final TypeReference<List<FieldError>> ERRORS = new TypeReference<>() {
  };

  private final UnitOfWorkFactory uowFactory;
  private final DocumentEndpoints documents;
  private final Document document;
  private final TillService tills;
  private final ItemsApi items;
  private final PricingApi pricing;
  private final StaffApi staff;
  private final Idempotency idempotency;
  private final ErrorLocalizer localizer;
  private final Clock clock;
  private final FindCartOperation findCart;
  private final LoadCartLinesOperation loadLines;
  private final ChangeCartStatusOperation changeStatus;
  private final ListSuspendedCartsOperation listSuspended;
  private final LoadPaymentsOperation loadPayments;
  private final TillApprovals approvals;
  private final LoadCartLimitStateOperation loadLimits;
  private final SetCartApproversOperation setApprovers;
  private final LoadReturnLinesOperation loadReturns;
  private final LoadReturnOriginalsOperation loadOriginals;
  private final FindReturnDaysOperation findReturnDays;

  public PosCartService(UnitOfWorkFactory uowFactory, DocumentEndpoints documents, Document document,
      TillService tills, ItemsApi items, PricingApi pricing, StaffApi staff, Idempotency idempotency,
      Messages messages, Clock clock, FindCartOperation findCart, LoadCartLinesOperation loadLines,
      ChangeCartStatusOperation changeStatus, ListSuspendedCartsOperation listSuspended,
      LoadPaymentsOperation loadPayments, TillApprovals approvals, LoadCartLimitStateOperation loadLimits,
      SetCartApproversOperation setApprovers, LoadReturnLinesOperation loadReturns,
      LoadReturnOriginalsOperation loadOriginals, FindReturnDaysOperation findReturnDays) {
    this.uowFactory = uowFactory;
    this.documents = documents;
    this.document = document;
    this.tills = tills;
    this.items = items;
    this.pricing = pricing;
    this.staff = staff;
    this.idempotency = idempotency;
    this.localizer = new ErrorLocalizer(messages);
    this.clock = clock;
    this.findCart = findCart;
    this.loadLines = loadLines;
    this.changeStatus = changeStatus;
    this.listSuspended = listSuspended;
    this.loadPayments = loadPayments;
    this.approvals = approvals;
    this.loadLimits = loadLimits;
    this.setApprovers = setApprovers;
    this.loadReturns = loadReturns;
    this.loadOriginals = loadOriginals;
    this.findReturnDays = findReturnDays;
  }

  /** A scan's answer: the cart, its warnings, the scans refused, and whether it replays an earlier request. */
  public record Scanned(Map<String, Object> answer, boolean replayed) {
  }

  /** A suspended cart in the store's list. */
  public record SuspendedView(long id, DrawerViews.Ref register, CustomerRef customer, String note,
      BigDecimal total, int lines, Instant suspendedAt, DrawerViews.EmployeeRef suspendedBy,
      DrawerViews.EmployeeRef openedBy) {
  }

  public record CustomerRef(long id, String customerNo, String name) {
  }

  // ---- routes ----

  /**
   * POST /pos/carts {customerId, salesStaffId, note, lines}: a new OPEN cart
   * on the till's register, in its open session (409 NO_OPEN_SESSION), when
   * the register has none open (409 CART_ALREADY_OPEN, param id).
   */
  public Map<String, Object> start(RequestContext rc, String deviceKey, JsonNode body) {
    CartForms.Change change = CartForms.start(body);
    Map<String, Object> fields = change.fields();
    Saved saved = uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, true);
      long sessionId = tills.openSession(uow, rc, till.register(), false).id();
      refuseOpenCart(uow, rc, till);
      fields.put(PosTransaction.STORE_ID.name(), till.register().storeId());
      fields.put(PosTransaction.REGISTER_ID.name(), till.register().id());
      fields.put(PosTransaction.SESSION_ID.name(), sessionId);
      fields.put(PosTransaction.OPENED_BY_EMPLOYEE_ID.name(), tills.employee(rc));
      Saved s = documents.createSaved(uow, rc, document, fields);
      StoredCart cart = findCart.execute(uow, FindCartOperation.Input.byId(rc.companyId(), s.id(), true))
          .orElseThrow();
      changeStatus.execute(uow, change(rc, cart, Change.MARK_OPEN));
      checkReturns(uow, rc, till, s.id(), List.of(), change.approval());
      checkLimits(uow, rc, till, s.id(), null, change.approval());
      return s;
    });
    return answer(rc, saved.id(), saved.warnings());
  }

  /** GET /pos/carts/current: the register's open cart (404 NO_OPEN_CART). */
  public Map<String, Object> current(RequestContext rc, String deviceKey) {
    long id = uowFactory.executeReadOnly(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      return findCart.execute(uow, FindCartOperation.Input.openOn(rc.companyId(), till.register().id(), false))
          .map(StoredCart::id).orElseThrow(() -> new ResourceNotFoundException("NO_OPEN_CART",
              "Register " + till.register().code() + " has no open cart"));
    });
    return answer(rc, id, List.of());
  }

  /** GET /pos/carts/{id}: a cart of the till's store, whatever its status (404 NOT_FOUND). */
  public Map<String, Object> get(RequestContext rc, String deviceKey, long id) {
    uowFactory.executeReadOnly(uow -> ofStore(uow, rc, tills.till(uow, rc, deviceKey, false), id, false));
    return answer(rc, id, List.of());
  }

  /**
   * PATCH /pos/carts/{id}: a change to the register's open cart, as a
   * document's PATCH (version, header fields, lines by id; §23.8): lines
   * added by product (a search), quantities, the customer, the sales staff,
   * the note, price overrides and discounts. 409 CART_NOT_OPEN,
   * CART_OF_ANOTHER_REGISTER, VERSION_CONFLICT (with "current"); 422
   * APPROVAL_REQUIRED, approval: INVALID_APPROVAL, APPROVER_LIMIT_EXCEEDED
   * (checkLimits).
   */
  public Map<String, Object> update(RequestContext rc, String deviceKey, long id, JsonNode body) {
    CartForms.Change patch = CartForms.patch(body);
    List<FieldError> warnings = withCurrent(rc, id, () -> uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      editable(uow, rc, till, id);
      CartState before = state(uow, rc, id);
      List<ReturnLine> returnsBefore = returnLines(uow, rc, id);
      List<FieldError> w = documents.update(uow, rc, document, id, patch.fields());
      checkReturns(uow, rc, till, id, returnsBefore, patch.approval());
      checkLimits(uow, rc, till, id, before, patch.approval());
      return w;
    }));
    return answer(rc, id, warnings);
  }

  /**
   * POST /pos/carts/{id}/scans {"scans": [{code, quantity}]}: what the till
   * scanned since its last write, in one request (scan coalescing, §33.17).
   * Each code is a barcode (its quantity multiplies the scan's) or a product
   * number. A scan of a product already on a line of the same unit with no
   * sales staff of its own adds to that line; others add lines. A scan that
   * can't be added is answered in "rejected" (scans[i].code: UNKNOWN_CODE,
   * PRODUCT_DISABLED, NOT_PRICED; scans[i].quantity: TOO_MANY_DECIMALS) and
   * the others are added. No version: scans add to whatever the cart is.
   * With an Idempotency-Key, a retry answers the cart as it is now and the
   * first request's refusals, adding nothing.
   */
  public Scanned scan(RequestContext rc, String deviceKey, long id, JsonNode body, String idempotencyHeader) {
    List<CartForms.Scan> scans = CartForms.scans(body);
    IdempotencyKey key = IdempotencyKey.fromHeader(rc.companyId(), rc.userId(), SCAN_SCOPE + "." + id,
        idempotencyHeader);
    String hash = Idempotency.hash(body);
    record Result(List<FieldError> rejected, List<FieldError> warnings, boolean replayed) {
    }
    Result result = uowFactory.execute(uow -> {
      if (key != null) {
        Optional<String> done = idempotency.begin(uow, key, hash);
        if (done.isPresent()) {
          return new Result(readErrors(done.get()), List.of(), true);
        }
      }
      Till till = tills.till(uow, rc, deviceKey, false);
      StoredCart cart = editable(uow, rc, till, id);
      List<FieldError> rejected = new ArrayList<>();
      List<Map<String, Object>> lines = merge(uow, rc, cart, scans, rejected);
      List<FieldError> warnings = List.of();
      if (lines != null) {
        CartState before = state(uow, rc, id);
        warnings = documents.update(uow, rc, document, id, body(cart.version(), lines));
        checkLimits(uow, rc, till, id, before, null);
      }
      if (key != null) {
        idempotency.complete(uow, key, writeErrors(rejected));
      }
      return new Result(rejected, warnings, false);
    });
    Map<String, Object> out = answer(rc, id, result.warnings());
    out.put("rejected", localizer.localize(result.rejected(), rc.language()));
    return new Scanned(out, result.replayed());
  }

  /**
   * POST /pos/carts/{id}/returns {"lines": [{lineId, quantity, locationId}],
   * version, approval}: sale lines of completed receipts (GET
   * /pos/receipts/{id}) brought back into the register's open cart as RETURN
   * lines. A line already brought back to the same location (or to any, with
   * none given) takes the quantity on; others add lines. Saved as a PATCH
   * (the cart's rules price them: CartReturns), then checkReturns. 409 as
   * PATCH; 403 PERMISSION_DENIED (pos.return.make, pos.return.late) without
   * an approval; 422 approval: INVALID_APPROVAL.
   */
  public Map<String, Object> returns(RequestContext rc, String deviceKey, long id, JsonNode body) {
    CartForms.Returns form = CartForms.returns(body);
    List<FieldError> warnings = withCurrent(rc, id, () -> uowFactory.execute(uow -> {
      try {
        Till till = tills.till(uow, rc, deviceKey, false);
        StoredCart cart = editable(uow, rc, till, id);
        checkVersion(cart, form.version());
        CartState before = state(uow, rc, id);
        List<ReturnLine> returnsBefore = returnLines(uow, rc, id);
        Map<Long, BigDecimal> grown = new LinkedHashMap<>();
        List<Map<String, Object>> added = new ArrayList<>();
        for (CartForms.Return r : form.lines()) {
          ReturnLine same = returnsBefore.stream().filter(l -> l.returnOfLineId() == r.lineId()
              && (r.locationId() == null || r.locationId().equals(l.locationId()))).findFirst().orElse(null);
          if (same != null) {
            grown.merge(same.id(), same.quantity().add(r.quantity()), (old, ignored) -> old.add(r.quantity()));
            continue;
          }
          Map<String, Object> line = added.stream().filter(l -> Long.valueOf(r.lineId()).equals(
              l.get(PosTransactionLine.RETURN_OF_LINE_ID.name())) && Objects.equals(r.locationId(),
                  l.get(PosTransactionLine.LOCATION_ID.name()))).findFirst().orElse(null);
          if (line != null) {
            line.put(PosTransactionLine.QUANTITY.name(),
                ((BigDecimal) line.get(PosTransactionLine.QUANTITY.name())).add(r.quantity()));
            continue;
          }
          line = new LinkedHashMap<>();
          line.put(PosTransactionLine.LINE_KIND.name(), LineKind.RETURN.name());
          line.put(PosTransactionLine.RETURN_OF_LINE_ID.name(), r.lineId());
          line.put(PosTransactionLine.QUANTITY.name(), r.quantity());
          if (r.locationId() != null) {
            line.put(PosTransactionLine.LOCATION_ID.name(), r.locationId());
          }
          added.add(line);
        }
        List<Map<String, Object>> lines = new ArrayList<>();
        for (CartLine l : loadLines.execute(uow, new LoadCartLinesOperation.Input(rc.companyId(), id))) {
          Map<String, Object> line = new LinkedHashMap<>();
          line.put("id", l.id());
          if (grown.containsKey(l.id())) {
            line.put(PosTransactionLine.QUANTITY.name(), grown.get(l.id()).toPlainString());
          }
          lines.add(line);
        }
        for (Map<String, Object> l : added) {
          l.put(PosTransactionLine.QUANTITY.name(), ((BigDecimal) l.get(PosTransactionLine.QUANTITY.name()))
              .toPlainString());
          lines.add(l);
        }
        List<FieldError> w = documents.update(uow, rc, document, id, body(cart.version(), lines));
        checkReturns(uow, rc, till, id, returnsBefore, form.approval());
        checkLimits(uow, rc, till, id, before, null);
        return w;
      } finally {
        if (form.approval() != null) {
          form.approval().wipe();
        }
      }
    }));
    return answer(rc, id, warnings);
  }

  /**
   * POST /pos/carts/{id}/suspend {note, version}: the open cart waits for
   * any register of the store; the register may start another. 409
   * EMPTY_CART (nothing to keep: void it).
   */
  public Map<String, Object> suspend(RequestContext rc, String deviceKey, long id, JsonNode body) {
    CartForms.Suspend form = CartForms.suspend(body);
    withCurrent(rc, id, () -> uowFactory.execute(uow -> {
      StoredCart cart = editable(uow, rc, tills.till(uow, rc, deviceKey, false), id);
      checkVersion(cart, form.version());
      if (cart.lines() == 0) {
        throw new ConflictException("EMPTY_CART", "The cart has no lines: void it instead");
      }
      changeStatus.execute(uow, new ChangeCartStatusOperation.Input(rc.companyId(), cart, Change.SUSPEND, null,
          null, tills.employee(rc), null, form.note() != null ? form.note() : cart.note(), null, clock.instant(),
          rc.userId(), rc.requestId()));
      return null;
    }));
    return answer(rc, id, List.of());
  }

  /** GET /pos/carts/suspended: the till's store's suspended carts, oldest first. */
  public List<SuspendedView> suspended(RequestContext rc, String deviceKey) {
    return uowFactory.executeReadOnly(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      List<SuspendedCart> carts = listSuspended.execute(uow, new ListSuspendedCartsOperation.Input(rc.companyId(),
          till.register().storeId()));
      Set<Long> ids = new HashSet<>();
      carts.forEach(c -> {
        ids.add(c.openedByEmployeeId());
        if (c.suspendedByEmployeeId() != null) {
          ids.add(c.suspendedByEmployeeId());
        }
      });
      Map<Long, Employee> employees = ids.isEmpty() ? Map.of() : staff.employees(uow, rc.companyId(), ids);
      return carts.stream().map(c -> new SuspendedView(c.id(), new DrawerViews.Ref(c.registerId(),
          c.registerCode(), null), c.customerId() == null ? null : new CustomerRef(c.customerId(), c.customerNo(),
          c.customerName()), c.note(), DrawerViews.money(c.total()), c.lines(), c.suspendedAt(),
          DrawerViews.employee(employees, c.suspendedByEmployeeId()),
          DrawerViews.employee(employees, c.openedByEmployeeId()))).toList();
    });
  }

  /**
   * POST /pos/carts/{id}/resume: a suspended cart of the store becomes the
   * till's register's open cart, in its open session (409 NO_OPEN_SESSION,
   * CART_ALREADY_OPEN, CART_NOT_SUSPENDED), priced again at today's prices.
   */
  public Map<String, Object> resume(RequestContext rc, String deviceKey, long id) {
    List<FieldError> warnings = uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, true);
      long sessionId = tills.openSession(uow, rc, till.register(), false).id();
      refuseOpenCart(uow, rc, till);
      StoredCart cart = ofStore(uow, rc, till, id, true);
      if (cart.status() != TransactionStatus.SUSPENDED) {
        throw (ConflictException) new ConflictException("CART_NOT_SUSPENDED", "The cart is " + cart.status()
            + ", not suspended").param("status", cart.status().name());
      }
      changeStatus.execute(uow, new ChangeCartStatusOperation.Input(rc.companyId(), cart, Change.RESUME,
          till.register().id(), sessionId, null, null, null, null, clock.instant(), rc.userId(), rc.requestId()));
      // a save with every line as it is: priced again on today's date
      StoredCart resumed = findCart.execute(uow, FindCartOperation.Input.byId(rc.companyId(), id, true))
          .orElseThrow();
      List<Map<String, Object>> lines = new ArrayList<>();
      for (CartLine l : loadLines.execute(uow, new LoadCartLinesOperation.Input(rc.companyId(), id))) {
        lines.add(Map.of("id", l.id()));
      }
      CartState before = state(uow, rc, id);
      List<FieldError> w = documents.update(uow, rc, document, id, body(resumed.version(), lines));
      checkLimits(uow, rc, till, id, before, null); // what was saved stays: an override at a higher list price too
      return w;
    });
    return answer(rc, id, warnings);
  }

  /**
   * POST /pos/carts/{id}/void {reasonCode, note, version}: the register's
   * open cart, or a suspended one of the store, voided for good. A cart with
   * lines needs pos.transaction.void, or an approval by an employee whose
   * POS role gives it (TillApprovals: recorded as voidApprovedByEmployeeId),
   * and an enabled VOID reason code (reasonCode: REQUIRED,
   * UNKNOWN_REASON_CODE); an empty one is dropped with neither. Nothing was
   * posted, so nothing is reversed.
   */
  public Map<String, Object> voidCart(RequestContext rc, String deviceKey, long id, JsonNode body) {
    CartForms.Void form = CartForms.voidCart(body);
    withCurrent(rc, id, () -> uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      StoredCart cart = ofStore(uow, rc, till, id, true);
      if (cart.status() == TransactionStatus.OPEN) {
        onThisRegister(till, cart);
      } else if (cart.status() != TransactionStatus.SUSPENDED) {
        throw notOpen(cart);
      }
      checkVersion(cart, form.version());
      refusePayments(uow, rc, cart);
      Long approvedBy = null;
      if (cart.lines() > 0) {
        approvedBy = approvals.requireOrApprove(uow, rc, till, VOID, form.approval());
      } else if (form.approval() != null) {
        form.approval().wipe(); // nothing to approve
      }
      Validation v = Validation.check();
      if (form.reasonCode() == null && cart.lines() > 0) {
        v.add("reasonCode", "REQUIRED", "is required: why the cart is voided");
      } else if (form.reasonCode() != null) {
        Reason reason = pricing.reasons(uow, rc.companyId(), Set.of(form.reasonCode())).get(form.reasonCode());
        if (reason == null || !reason.isEnabled() || reason.kind() != ReasonKind.VOID) {
          v.add("reasonCode", "UNKNOWN_REASON_CODE", "no enabled VOID reason code " + form.reasonCode(),
              Validation.params("code", form.reasonCode(), "kind", ReasonKind.VOID.name()));
        }
      }
      v.throwIfInvalid();
      changeStatus.execute(uow, new ChangeCartStatusOperation.Input(rc.companyId(), cart, Change.VOID, null,
          null, tills.employee(rc), form.reasonCode(), form.note(), approvedBy, clock.instant(), rc.userId(),
          rc.requestId()));
      return null;
    }));
    return answer(rc, id, List.of());
  }

  // ---- scans ----

  /**
   * The cart's lines as a document body after the scans: every stored line
   * by its id (with its new quantity when a scan adds to it), then the new
   * lines. Refused scans go to {@code rejected}; null when every scan was.
   */
  private List<Map<String, Object>> merge(UnitOfWork uow, RequestContext rc, StoredCart cart,
      List<CartForms.Scan> scans, List<FieldError> rejected) {
    List<CodeMatch> matches = new ArrayList<>();
    Set<Long> productIds = new HashSet<>();
    for (CartForms.Scan s : scans) {
      CodeMatch m = items.findByCode(uow, rc.companyId(), s.code()).orElse(null);
      matches.add(m);
      if (m != null) {
        productIds.add(m.productId());
      }
    }
    Map<Long, ProductInfo> products = productIds.isEmpty() ? Map.of()
        : items.products(uow, rc.companyId(), productIds);
    List<CartLine> stored = loadLines.execute(uow, new LoadCartLinesOperation.Input(rc.companyId(), cart.id()));
    Map<Long, BigDecimal> quantities = new LinkedHashMap<>(); // stored line id -> its new quantity
    List<Map<String, Object>> added = new ArrayList<>();
    for (int i = 0; i < scans.size(); i++) {
      CartForms.Scan s = scans.get(i);
      CodeMatch m = matches.get(i);
      ProductInfo p = m == null ? null : products.get(m.productId());
      String at = "scans[" + i + "]";
      if (m == null || p == null) {
        rejected.add(new FieldError(at + ".code", "UNKNOWN_CODE", "no product has the code " + s.code(),
            Map.of("code", s.code())));
        continue;
      }
      if (!p.isEnabled()) {
        rejected.add(new FieldError(at + ".code", "PRODUCT_DISABLED", "product " + p.productNo() + " is disabled",
            Map.of("productNo", p.productNo())));
        continue;
      }
      if (p.currencyId() != cart.currencyId()) {
        rejected.add(new FieldError(at + ".code", "NOT_PRICED", "product " + p.productNo()
            + " is priced in another currency", Map.of("productNo", p.productNo())));
        continue;
      }
      BigDecimal quantity = s.quantity().multiply(m.quantity());
      if (quantity.stripTrailingZeros().scale() > 4) {
        rejected.add(new FieldError(at + ".quantity", "TOO_MANY_DECIMALS", "must have at most 4 decimals",
            Map.of("scale", 4)));
        continue;
      }
      CartLine same = stored.stream().filter(l -> l.kind() == LineKind.SALE && l.productId() == p.id()
          && l.unitOfMeasureId() == p.unitOfMeasureId() && l.salesStaffId() == null).findFirst().orElse(null);
      if (same != null) {
        quantities.merge(same.id(), same.quantity().add(quantity), (old, ignored) -> old.add(quantity));
        continue;
      }
      Map<String, Object> line = added.stream().filter(l -> Long.valueOf(p.id()).equals(l.get("productId")))
          .findFirst().orElse(null);
      if (line != null) {
        line.put("quantity", ((BigDecimal) line.get("quantity")).add(quantity));
        continue;
      }
      line = new LinkedHashMap<>();
      line.put("productId", p.id());
      line.put("quantity", quantity);
      if (m.barcode() != null) {
        line.put("barcode", m.barcode());
      }
      added.add(line);
    }
    if (quantities.isEmpty() && added.isEmpty()) {
      return null;
    }
    List<Map<String, Object>> lines = new ArrayList<>();
    for (CartLine l : stored) {
      Map<String, Object> line = new LinkedHashMap<>();
      line.put("id", l.id());
      if (quantities.containsKey(l.id())) {
        line.put("quantity", quantities.get(l.id()).toPlainString());
      }
      lines.add(line);
    }
    for (Map<String, Object> l : added) {
      l.put("quantity", ((BigDecimal) l.get("quantity")).toPlainString());
      lines.add(l);
    }
    return lines;
  }

  // ---- returns (§33.10, §33.15 step 5a) ----

  private List<ReturnLine> returnLines(UnitOfWork uow, RequestContext rc, long id) {
    return loadReturns.execute(uow, new LoadReturnLinesOperation.Input(rc.companyId(), id));
  }

  /**
   * After a save of the cart: each RETURN line added, or whose quantity grew,
   * needs pos.return.make, and pos.return.late when the receipt it comes
   * from is past the store's return days (its business date + return days
   * before the session's). The cashier's POS role, or else {@code approval}:
   * one approver holding every permission the cashier lacks (403
   * PERMISSION_DENIED without one; 422 approval: INVALID_APPROVAL). The
   * approver (none: the cashier) is written on those lines and an approval
   * audited. A line that shrank or stayed keeps its approver. An approval
   * with nothing to approve is left for checkLimits.
   *
   * @param before the cart's RETURN lines before the save
   */
  private void checkReturns(UnitOfWork uow, RequestContext rc, Till till, long id, List<ReturnLine> before,
      TillApprovals.Approval approval) {
    Map<Long, BigDecimal> was = new HashMap<>();
    before.forEach(l -> was.put(l.id(), l.quantity()));
    List<ReturnLine> grown = returnLines(uow, rc, id).stream().filter(l -> !was.containsKey(l.id())
        || l.quantity().compareTo(was.get(l.id())) > 0).toList();
    if (grown.isEmpty()) {
      return;
    }
    List<String> needed = new ArrayList<>(List.of(RETURN));
    Map<Long, OriginalLine> originals = loadOriginals.execute(uow, new LoadReturnOriginalsOperation.Input(
        rc.companyId(), grown.stream().map(ReturnLine::returnOfLineId).distinct().toList()));
    int days = findReturnDays.execute(uow, new FindReturnDaysOperation.Input(rc.companyId(),
        till.register().storeId())).orElse(0);
    LocalDate today = tills.openSession(uow, rc, till.register(), false).businessDate();
    boolean late = grown.stream().map(l -> originals.get(l.returnOfLineId())).anyMatch(o -> o != null
        && o.businessDate() != null && o.businessDate().plusDays(days).isBefore(today));
    if (late) {
      needed.add(RETURN_LATE);
    }
    List<String> missing = needed.stream().filter(p -> !rc.hasPermission(p)).toList();
    Long approverId = null;
    if (!missing.isEmpty()) {
      if (approval == null) {
        missing.forEach(p -> approvals.requireOrApprove(uow, rc, till, p, null)); // 403 PERMISSION_DENIED
      } else {
        StaffApi.PosEmployee approver = approvals.approver(uow, till, rc.companyId(), approval, missing.get(0));
        if (!approver.permissions().containsAll(missing)) {
          throw TillApprovals.invalid();
        }
        approverId = approver.id();
      }
    }
    Map<Long, Long> lines = new LinkedHashMap<>();
    for (ReturnLine l : grown) {
      if (!Objects.equals(l.approvedByEmployeeId(), approverId)) {
        lines.put(l.id(), approverId);
      }
    }
    if (!lines.isEmpty() || approverId != null) {
      setApprovers.execute(uow, new SetCartApproversOperation.Input(rc.companyId(), id, lines, false, null,
          approverId, missing, clock.instant(), rc.userId(), rc.requestId()));
    }
  }

  // ---- limits and approvals (§32.7, §33.15 step 4f) ----

  private CartState state(UnitOfWork uow, RequestContext rc, long id) {
    return loadLimits.execute(uow, new LoadCartLimitStateOperation.Input(rc.companyId(), id)).orElseThrow();
  }

  /**
   * After a save of the cart: what each line and the cart ask (CartLimits)
   * against the cashier's POS role's limits. What asks nothing, or no more
   * than it did when saved (keeping its approver), or what the cashier's
   * limits cover passes; the rest needs {@code approval}. Without one: 422
   * APPROVAL_REQUIRED on each field asking too much (params what, value,
   * limit; no figures below cost). With one: the approver (TillApprovals,
   * with pos.sale.make: anyone who may sell at this store) must cover it
   * all, else 422 approval: APPROVER_LIMIT_EXCEEDED (param employeeNo) and
   * APPROVAL_REQUIRED on what they don't cover with their limits. Then each
   * approver is written where it changed, and an approval given is audited.
   * An approval with nothing to approve is ignored, unchecked.
   *
   * @param before the cart before the save; null for a new one
   */
  private void checkLimits(UnitOfWork uow, RequestContext rc, Till till, long id, CartState before,
      TillApprovals.Approval approval) {
    try {
      CartState after = state(uow, rc, id);
      Set<Long> productIds = new HashSet<>();
      after.lines().forEach(l -> productIds.add(l.productId()));
      Map<Long, BigDecimal> costs = new HashMap<>();
      if (!productIds.isEmpty()) {
        items.products(uow, rc.companyId(), productIds).forEach((pid, p) -> {
          if (p.unitCost() != null) {
            costs.put(pid, p.unitCost());
          }
        });
      }
      List<Subject> subjects = CartLimits.subjects(before, after, costs);
      Limits mine = subjects.stream().allMatch(s -> s.asks().isEmpty()) ? Limits.NONE
          : staff.posEmployee(uow, rc.companyId(), tills.employee(rc), till.register().storeSiteId())
              .map(StaffApi.PosEmployee::limits).orElse(Limits.NONE);
      Map<Subject, Long> wanted = new LinkedHashMap<>();
      List<Subject> asking = new ArrayList<>();
      for (Subject s : subjects) {
        if (s.asks().isEmpty()) {
          wanted.put(s, null);
        } else if (s.kept()) {
          wanted.put(s, s.approvedBefore());
        } else if (s.beyond(mine).isEmpty()) {
          wanted.put(s, null); // the cashier answers for it
        } else {
          asking.add(s);
        }
      }
      Long approverId = null;
      List<String> approved = new ArrayList<>();
      if (!asking.isEmpty()) {
        Validation v = Validation.check();
        if (approval == null) {
          asking.forEach(s -> s.beyond(mine).forEach(a -> v.add(a.path(), "APPROVAL_REQUIRED",
              "is above your limit: an approval is needed", CartLimits.params(a, mine))));
          v.throwIfInvalid();
        }
        StaffApi.PosEmployee approver = approvals.approver(uow, till, rc.companyId(), approval, PosService.SIGN_IN);
        for (Subject s : asking) {
          s.beyond(approver.limits()).forEach(a -> v.add(a.path(), "APPROVAL_REQUIRED",
              "is above the approver's limit too", CartLimits.params(a, approver.limits())));
        }
        if (!v.isValid()) {
          v.add(TillApprovals.FIELD, "APPROVER_LIMIT_EXCEEDED", approver.employeeNo()
              + "'s limits don't cover it", Validation.params("employeeNo", approver.employeeNo()));
          v.throwIfInvalid();
        }
        approverId = approver.id();
        for (Subject s : asking) {
          wanted.put(s, approverId);
          s.beyond(mine).forEach(a -> approved.add(a.path()));
        }
      }
      Map<Long, Long> lines = new LinkedHashMap<>();
      boolean cartChanged = false;
      Long cartApprover = null;
      for (Map.Entry<Subject, Long> e : wanted.entrySet()) {
        Subject s = e.getKey();
        if (Objects.equals(s.approvedBefore(), e.getValue())) {
          continue;
        }
        if (s.cart()) {
          cartChanged = true;
          cartApprover = e.getValue();
        } else {
          lines.put(s.lineId(), e.getValue());
        }
      }
      if (!lines.isEmpty() || cartChanged || approverId != null) {
        setApprovers.execute(uow, new SetCartApproversOperation.Input(rc.companyId(), id, lines, cartChanged,
            cartApprover, approverId, approved, clock.instant(), rc.userId(), rc.requestId()));
      }
    } finally {
      if (approval != null) {
        approval.wipe();
      }
    }
  }

  // ---- checks ----

  /** A cart of the till's store (404 NOT_FOUND otherwise: another store's carts aren't this till's). */
  private StoredCart ofStore(UnitOfWork uow, RequestContext rc, Till till, long id, boolean lock) {
    return findCart.execute(uow, FindCartOperation.Input.byId(rc.companyId(), id, lock))
        .filter(c -> c.storeId() == till.register().storeId())
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Cart " + id + " not found"));
  }

  /**
   * The till's register's open cart, locked, to change: CART_NOT_OPEN,
   * CART_OF_ANOTHER_REGISTER, CART_HAS_PAYMENTS.
   */
  private StoredCart editable(UnitOfWork uow, RequestContext rc, Till till, long id) {
    StoredCart cart = atTheTill(uow, rc, till, id);
    refusePayments(uow, rc, cart);
    return cart;
  }

  /**
   * The till's register's open cart, locked, to pay for or complete (409
   * CART_NOT_OPEN with its status, CART_OF_ANOTHER_REGISTER; 404 NOT_FOUND
   * for a cart of another store).
   */
  StoredCart atTheTill(UnitOfWork uow, RequestContext rc, Till till, long id) {
    StoredCart cart = ofStore(uow, rc, till, id, true);
    if (cart.status() != TransactionStatus.OPEN) {
      throw notOpen(cart);
    }
    onThisRegister(till, cart);
    return cart;
  }

  /** 409 CART_HAS_PAYMENTS (param count) once a payment is taken: the cart is what was paid for. */
  private void refusePayments(UnitOfWork uow, RequestContext rc, StoredCart cart) {
    long approved = loadPayments.execute(uow, new LoadPaymentsOperation.Input(rc.companyId(), cart.id())).stream()
        .filter(p -> p.status() == PaymentStatus.APPROVED).count();
    if (approved > 0) {
      throw (ConflictException) new ConflictException("CART_HAS_PAYMENTS", "The cart has " + approved
          + " payment(s): void them before changing, suspending or voiding it").param("count", approved);
    }
  }

  private static void onThisRegister(Till till, StoredCart cart) {
    if (cart.registerId() != till.register().id()) {
      throw new ConflictException("CART_OF_ANOTHER_REGISTER", "The cart is open on another register");
    }
  }

  private static ConflictException notOpen(StoredCart cart) {
    return (ConflictException) new ConflictException("CART_NOT_OPEN", "The cart is " + cart.status()
        + ": it no longer changes").param("status", cart.status().name());
  }

  private void refuseOpenCart(UnitOfWork uow, RequestContext rc, Till till) {
    findCart.execute(uow, FindCartOperation.Input.openOn(rc.companyId(), till.register().id(), false))
        .ifPresent(c -> {
          throw (ConflictException) new ConflictException("CART_ALREADY_OPEN", "Register "
              + till.register().code() + " already has an open cart: suspend or void it first")
              .param("id", c.id());
        });
  }

  private static void checkVersion(StoredCart cart, Long version) {
    if (version != null && version != cart.version()) {
      throw new ConflictException("VERSION_CONFLICT", "The cart changed since it was read");
    }
  }

  // ---- answers ----

  Map<String, Object> answer(RequestContext rc, long id, List<FieldError> warnings) {
    Map<String, Object> out = new LinkedHashMap<>();
    Map<String, Object> cart = documents.read(rc, document, id);
    out.put("cart", cart);
    out.put("checkout", uowFactory.executeReadOnly(uow -> CheckoutViews.of(
        new BigDecimal(String.valueOf(cart.get(PosTransaction.TOTAL.name()))),
        loadPayments.execute(uow, new LoadPaymentsOperation.Input(rc.companyId(), id)))));
    out.put("warnings", localizer.localize(warnings, rc.language()));
    return out;
  }

  /** A VERSION_CONFLICT carries the cart as it is now, for the till's conflict handling. */
  private <T> T withCurrent(RequestContext rc, long id, Supplier<T> work) {
    try {
      return work.get();
    } catch (ErpException e) {
      if ("VERSION_CONFLICT".equals(e.code()) && e.current() == null) {
        throw e.withCurrent(documents.read(rc, document, id));
      }
      throw e;
    }
  }

  private static Map<String, Object> body(long version, List<Map<String, Object>> lines) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("version", version);
    body.put(CartCalculationService.LINES, lines);
    return body;
  }

  private ChangeCartStatusOperation.Input change(RequestContext rc, StoredCart cart, Change change) {
    return new ChangeCartStatusOperation.Input(rc.companyId(), cart, change, null, null, null, null, null, null,
        clock.instant(), rc.userId(), rc.requestId());
  }

  private static String writeErrors(List<FieldError> errors) {
    try {
      return JSON.writeValueAsString(errors);
    } catch (JsonProcessingException e) {
      throw new IllegalStateException(e);
    }
  }

  private static List<FieldError> readErrors(String json) {
    try {
      return JSON.readValue(json, ERRORS);
    } catch (JsonProcessingException e) {
      return List.of();
    }
  }
}
