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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CodeMatch;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductUnits;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.UnitInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.pos.CartLimits.CartState;
import com.lesconstructionssapete.stempyerpserver.modules.pos.CartLimits.Subject;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.CartLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.StoredCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.StoredPayment;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.SuspendedCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.OriginalLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.PastPriceLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.PostVoidOriginal;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.ReturnLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.TillService.Till;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ChangeCartStatusOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ChangeCartStatusOperation.Change;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindCartOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ReleasePickupLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCartLimitStateOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ListQuotesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ListSuspendedCartsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindReturnDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindPriceAdjustmentDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadPastPriceLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCartLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadPaymentsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadReturnLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadReturnOriginalsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LockPostVoidOriginalOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.MarkPostVoidOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.NumberPaymentLinesOperation;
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
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.Idempotency;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.NumberRequest;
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
 *
 * <p>
 * Step 5b: a cart may hold sales and returns (an exchange); a RETURN line
 * without a receipt needs pos.return.noReceipt. One approval covers all a
 * save needs, returns and limits (checkApprovals). A post-void
 * (pos.transaction.postVoid) opens a cart bringing back a receipt of this
 * session whole; it then changes no more (POST_VOID_LOCKED).
 *
 * <p>
 * Step 5c: a PRICE_ADJUSTMENT line (the price adjustments route, or a PATCH)
 * needs pos.price.adjust when added, and is refused past the store's
 * price_adjustment_days (PRICE_ADJUSTMENT_EXPIRED: no approval lifts it); a
 * sale line given a past price, or another past date, needs
 * pos.price.historical. Both are approved like the returns, by the same one
 * approval; a past price's approver is kept on the line apart from its
 * limits' (priceDateApprovedByEmployeeId). A scan never adds to a line at a
 * past price.
 *
 * <p>
 * Step 9c, quotes (§33.8): isQuote is the cart's toggle. A quote needs a
 * customer other than the walk-in and holds sale lines only
 * (CartCalculationService); it is not paid (CART_IS_QUOTE). Saving it
 * (POST /pos/carts/{id}/quote) gives it its number once (pos.quote, per
 * store) and the status QUOTE: it waits for any register of the company,
 * found by GET /pos/carts/quotes, read, resumed (moving to that register's
 * store) or voided there. Its sale lines keep their price from then on
 * (quotedOn); switching the toggle off makes it a sale at those prices.
 */
public class PosCartService {

  /** Taking goods back on a receipt (§33.10). */
  public static final String RETURN = "pos.return.make";
  /** Taking goods back after the store's return days. */
  public static final String RETURN_LATE = "pos.return.late";
  /** Taking goods back without a receipt, at the lowest price of the store's window (§33.10). */
  public static final String RETURN_NO_RECEIPT = "pos.return.noReceipt";
  /** Undoing a completed receipt while its drawer session is open (§33.10). */
  public static final String POST_VOID = "pos.transaction.postVoid";
  /** Voiding a cart with lines; an empty one is dropped with pos.sale.make. */
  public static final String VOID = "pos.transaction.void";
  /** Selling a line at a past date's price (honouring an ad, a quote or a flyer, §33.10). */
  public static final String PRICE_HISTORICAL = "pos.price.historical";
  /** Crediting the drop in price of a line sold (a price adjustment, §33.10). */
  public static final String PRICE_ADJUST = "pos.price.adjust";
  static final String SCAN_SCOPE = "pos.cart.scans";
  /** Quotes' numbers (§33.15 step 9c): per store, gaps allowed. */
  public static final String QUOTE_TYPE = "pos.quote";
  /** The quote's store's id, the series' only parameter. */
  public static final String QUOTE_STORE = "STORE";

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private static final TypeReference<List<FieldError>> ERRORS = new TypeReference<>() {
  };

  private final UnitOfWorkFactory uowFactory;
  private final DocumentEndpoints documents;
  private final Document document;
  private final Views views;
  private final TillService tills;
  private final ItemsApi items;
  private final PricingApi pricing;
  private final StaffApi staff;
  private final Idempotency idempotency;
  private final ErrorLocalizer localizer;
  private final Clock clock;
  private final ReleasePickupLinesOperation releasePickup;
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
  private final LockPostVoidOriginalOperation lockOriginal;
  private final MarkPostVoidOperation markPostVoid;
  private final LoadPastPriceLinesOperation loadPastPrices;
  private final FindPriceAdjustmentDaysOperation findAdjustmentDays;
  private final DocumentNumbers numbers;
  private final ListQuotesOperation listQuotes;
  private final CustomersApi customers;
  private final NumberPaymentLinesOperation numberPayments;

  /** What the answers read: a live cart with its lines, a finished transaction with its payments. */
  public record Views(Document live, Document finished) {
  }

  /** @param document the cart as it is written: its product lines only (a payment is the payment routes') */
  public PosCartService(UnitOfWorkFactory uowFactory, DocumentEndpoints documents, Document document, Views views,
      TillService tills, ItemsApi items, PricingApi pricing, StaffApi staff, Idempotency idempotency,
      Messages messages, Clock clock, FindCartOperation findCart, LoadCartLinesOperation loadLines,
      ChangeCartStatusOperation changeStatus, ListSuspendedCartsOperation listSuspended,
      LoadPaymentsOperation loadPayments, TillApprovals approvals, LoadCartLimitStateOperation loadLimits,
      SetCartApproversOperation setApprovers, LoadReturnLinesOperation loadReturns,
      LoadReturnOriginalsOperation loadOriginals, FindReturnDaysOperation findReturnDays,
      LockPostVoidOriginalOperation lockOriginal, MarkPostVoidOperation markPostVoid,
      LoadPastPriceLinesOperation loadPastPrices, FindPriceAdjustmentDaysOperation findAdjustmentDays,
      DocumentNumbers numbers, ListQuotesOperation listQuotes, ReleasePickupLinesOperation releasePickup,
      CustomersApi customers, NumberPaymentLinesOperation numberPayments) {
    this.numberPayments = numberPayments;
    this.uowFactory = uowFactory;
    this.documents = documents;
    this.document = document;
    this.views = views;
    this.tills = tills;
    this.items = items;
    this.pricing = pricing;
    this.staff = staff;
    this.idempotency = idempotency;
    this.localizer = new ErrorLocalizer(messages);
    this.clock = clock;
    this.findCart = findCart;
    this.releasePickup = releasePickup;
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
    this.lockOriginal = lockOriginal;
    this.markPostVoid = markPostVoid;
    this.loadPastPrices = loadPastPrices;
    this.findAdjustmentDays = findAdjustmentDays;
    this.numbers = numbers;
    this.listQuotes = listQuotes;
    this.customers = customers;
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

  /** A saved quote in the company's list (§33.15 step 9c). */
  public record QuoteView(long id, String quoteNo, DrawerViews.Ref store, CustomerRef customer, String note,
      BigDecimal total, int lines, LocalDate quotedOn, Instant quotedAt, DrawerViews.EmployeeRef quotedBy) {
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
    todayIsNoPastPrice(fields, rc.today());
    Saved saved = uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, true);
      long sessionId = tills.openSession(uow, rc, till.register(), false).id();
      refuseOpenCart(uow, rc, till);
      fields.put(PosCart.STORE_ID.name(), till.register().storeId());
      fields.put(PosCart.REGISTER_ID.name(), till.register().id());
      fields.put(PosCart.SESSION_ID.name(), sessionId);
      fields.put(PosCart.OPENED_BY_EMPLOYEE_ID.name(), tills.employee(rc));
      Saved s = documents.createSaved(uow, rc, document, fields);
      StoredCart cart = findCart.execute(uow, FindCartOperation.Input.byId(rc.companyId(), s.id(), true))
          .orElseThrow();
      changeStatus.execute(uow, change(rc, cart, Change.MARK_OPEN));
      checkApprovals(uow, rc, till, s.id(), Before.EMPTY, null, change.approval());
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

  /**
   * GET /pos/carts/{id}: a cart of the till's store, whatever its status, or
   * a saved quote of any store (404 NOT_FOUND).
   */
  public Map<String, Object> get(RequestContext rc, String deviceKey, long id) {
    uowFactory.executeReadOnly(uow -> ofStoreOrQuote(uow, rc, tills.till(uow, rc, deviceKey, false), id, false));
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
    todayIsNoPastPrice(patch.fields(), rc.today());
    List<FieldError> warnings = withCurrent(rc, id, () -> uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      editable(uow, rc, till, id);
      CartState before = state(uow, rc, id);
      Before lines = before(uow, rc, id);
      List<Integer> sent = withoutPayments(uow, rc, id, patch.fields());
      try {
        List<FieldError> w = save(uow, rc, id, patch.fields());
        checkApprovals(uow, rc, till, id, lines, before, patch.approval());
        return w;
      } catch (ValidationFailedException e) {
        throw asSent(e, sent);
      }
    }));
    return answer(rc, id, warnings);
  }

  /** The cart's document saved in the caller's transaction, its payment lines numbered after its products. */
  private List<FieldError> save(UnitOfWork uow, RequestContext rc, long id, Map<String, Object> body) {
    List<FieldError> warnings = documents.update(uow, rc, document, id, body);
    numberPayments.execute(uow, new NumberPaymentLinesOperation.Input(rc.companyId(), id));
    return warnings;
  }

  /**
   * A PATCH's lines without the cart's payments: a till sends back the lines
   * it was given, payments among them, by id. They aren't the document's to
   * change: named by id alone, they are taken out of {@code fields} (left
   * out or not, they stay); with anything else on it, a payment is left in,
   * for the document to refuse (UNKNOWN_LINE). Returns each remaining line's
   * index in the request.
   */
  private List<Integer> withoutPayments(UnitOfWork uow, RequestContext rc, long id, Map<String, Object> fields) {
    if (!(fields.get(CartCalculationService.LINES) instanceof List<?> lines)) {
      return List.of();
    }
    Set<String> payments = new HashSet<>();
    loadPayments.execute(uow, new LoadPaymentsOperation.Input(rc.companyId(), id))
        .forEach(p -> payments.add(String.valueOf(p.id())));
    List<Object> kept = new ArrayList<>();
    List<Integer> sent = new ArrayList<>();
    for (int i = 0; i < lines.size(); i++) {
      if (lines.get(i) instanceof Map<?, ?> l && l.size() == 1 && payments.contains(String.valueOf(l.get("id")))) {
        continue;
      }
      kept.add(lines.get(i));
      sent.add(i);
    }
    fields.put(CartCalculationService.LINES, kept);
    return sent;
  }

  private static final Pattern LINE_PATH = Pattern.compile("^" + CartCalculationService.LINES + "\\[(\\d+)]");

  /** The errors on the lines the till sent: withoutPayments moved some. */
  private static ValidationFailedException asSent(ValidationFailedException e, List<Integer> sent) {
    List<FieldError> errors = e.fieldErrors().stream().map(f -> {
      Matcher m = LINE_PATH.matcher(f.field());
      int i = m.find() ? Integer.parseInt(m.group(1)) : -1;
      return i < 0 || i >= sent.size() || sent.get(i) == i ? f : new FieldError(CartCalculationService.LINES + "["
          + sent.get(i) + "]" + f.field().substring(m.end()), f.code(), f.message(), f.params());
    }).toList();
    return errors.equals(e.fieldErrors()) ? e : new ValidationFailedException(e.getMessage(), errors);
  }

  /**
   * A line sent with today's date, or none, as its priceDate is at today's
   * price: its date and its reason are cleared in the body, as the client's
   * values are written over what calculate computes (§33.10).
   * A date that doesn't parse is left for the field's own check.
   */
  @SuppressWarnings("unchecked")
  private static void todayIsNoPastPrice(Map<String, Object> fields, LocalDate today) {
    if (!(fields.get(CartCalculationService.LINES) instanceof List<?> lines)) {
      return;
    }
    String date = PosCartLine.PRICE_DATE.name(), reason = PosCartLine.PRICE_DATE_REASON_CODE.name();
    for (Object o : lines) {
      if (o instanceof Map<?, ?> m && m.containsKey(date)) {
        Map<String, Object> line = (Map<String, Object>) m;
        Object value = line.get(date);
        boolean undated = value == null || value instanceof String v && (v.isBlank() || v.equals(today.toString()));
        if (undated) {
          line.put(date, null);
          line.put(reason, null);
        }
      }
    }
  }

  /**
   * POST /pos/carts/{id}/scans {"scans": [{code, quantity}], approval}: what the till
   * scanned since its last write, in one request (scan coalescing, §33.17).
   * Each code is a barcode (its quantity multiplies the scan's) or a product
   * number. A scan of a product already on a line of the same unit with no
   * sales staff of its own and no past price adds to that line; others add
   * lines. A scan is in its barcode's unit (a product number: the sales
   * unit), and adds only to a line in that unit (§33.17). A scan that
   * can't be added is answered in "rejected" (scans[i].code: UNKNOWN_CODE,
   * PRODUCT_DISABLED, NOT_PRICED, NOT_SELLABLE, UNIT_DISABLED;
   * scans[i].quantity: TOO_MANY_DECIMALS, more decimals than the unit
   * allows) and the others are added. No version: scans add to whatever the cart is.
   * With an Idempotency-Key, a retry answers the cart as it is now and the
   * first request's refusals, adding nothing. An approval, as on a PATCH:
   * a price that dropped since can make a discount already on the cart ask
   * for one (422 APPROVAL_REQUIRED, nothing added).
   */
  public Scanned scan(RequestContext rc, String deviceKey, long id, JsonNode body, String idempotencyHeader) {
    CartForms.Scans form = CartForms.scans(body);
    try {
      return scan(rc, deviceKey, id, form, Idempotency.hash(TillApprovals.withoutApproval(body)), idempotencyHeader);
    } finally {
      if (form.approval() != null) {
        form.approval().wipe();
      }
    }
  }

  private Scanned scan(RequestContext rc, String deviceKey, long id, CartForms.Scans form, String hash,
      String idempotencyHeader) {
    IdempotencyKey key = IdempotencyKey.fromHeader(rc.companyId(), rc.userId(), SCAN_SCOPE + "." + id,
        idempotencyHeader);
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
      List<Map<String, Object>> lines = merge(uow, rc, cart, form.scans(), rejected);
      List<FieldError> warnings = List.of();
      if (lines != null) {
        CartState before = state(uow, rc, id);
        warnings = save(uow, rc, id, body(cart.version(), lines));
        checkApprovals(uow, rc, till, id, null, before, form.approval());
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
   * POST /pos/carts/{id}/returns {"lines": [{lineId | code | productId,
   * quantity, locationId}], version, approval}: goods brought back into the
   * register's open cart as RETURN lines, beside its sales if any (an
   * exchange). A lineId is a sale line of a completed receipt (GET
   * /pos/receipts/{id}); a code (a barcode, its quantity multiplying, or a
   * product number) or a productId is a return without a receipt. A line
   * already brought back to the same location (or to any, with none given)
   * takes the quantity on: the same sale line, or without a receipt the
   * same product; others add lines. Saved as a PATCH (the cart's rules price
   * them: CartReturns, CartCalculationService), then checkApprovals. 409 as
   * PATCH; 422 lines[i].code UNKNOWN_CODE, lines[i].productId NOT_FOUND; 403
   * PERMISSION_DENIED (pos.return.make, pos.return.late,
   * pos.return.noReceipt) without an approval; 422 approval:
   * INVALID_APPROVAL. A cart without a customer takes the customer of the
   * first receipt brought back (not the walk-in), as a post-void does, so a
   * refund may go back to their account (§33.15 step 7c2).
   */
  public Map<String, Object> returns(RequestContext rc, String deviceKey, long id, JsonNode body) {
    CartForms.Returns form = CartForms.returns(body);
    List<FieldError> warnings = withCurrent(rc, id, () -> uowFactory.execute(uow -> {
      try {
        Till till = tills.till(uow, rc, deviceKey, false);
        StoredCart cart = editable(uow, rc, till, id);
        checkVersion(cart, form.version());
        CartState before = state(uow, rc, id);
        Before linesBefore = before(uow, rc, id);
        List<ReturnLine> returnsBefore = linesBefore.returns().stream().filter(l -> !l.isAdjustment()).toList();
        List<ReturnAsk> asks = asks(uow, rc, form.lines());
        Map<Long, BigDecimal> grown = new LinkedHashMap<>();
        List<Map<String, Object>> added = new ArrayList<>();
        for (ReturnAsk r : asks) {
          ReturnLine same = returnsBefore.stream().filter(l -> r.sameAs(l.returnOfLineId(), l.productId(),
              l.unitOfMeasureId())
              && (r.locationId() == null || r.locationId().equals(l.locationId()))).findFirst().orElse(null);
          if (same != null) {
            grown.merge(same.id(), same.quantity().add(r.quantity()), (old, ignored) -> old.add(r.quantity()));
            continue;
          }
          Map<String, Object> line = added.stream().filter(l -> r.sameAs(
              (Long) l.get(PosCartLine.RETURN_OF_LINE_ID.name()),
              (Long) l.get(PosCartLine.PRODUCT_ID.name()),
              (Long) l.get(PosCartLine.UNIT_OF_MEASURE_ID.name())) && Objects.equals(r.locationId(),
                  l.get(PosCartLine.LOCATION_ID.name()))).findFirst().orElse(null);
          if (line != null) {
            line.put(PosCartLine.QUANTITY.name(),
                ((BigDecimal) line.get(PosCartLine.QUANTITY.name())).add(r.quantity()));
            continue;
          }
          line = new LinkedHashMap<>();
          line.put(PosCartLine.LINE_KIND.name(), LineKind.RETURN.name());
          if (r.lineId() != null) {
            line.put(PosCartLine.RETURN_OF_LINE_ID.name(), r.lineId());
          } else {
            line.put(PosCartLine.PRODUCT_ID.name(), r.productId());
            line.put(PosCartLine.UNIT_OF_MEASURE_ID.name(), r.unitOfMeasureId());
          }
          line.put(PosCartLine.QUANTITY.name(), r.quantity());
          if (r.locationId() != null) {
            line.put(PosCartLine.LOCATION_ID.name(), r.locationId());
          }
          added.add(line);
        }
        List<Map<String, Object>> lines = new ArrayList<>();
        for (CartLine l : loadLines.execute(uow, new LoadCartLinesOperation.Input(rc.companyId(), id))) {
          Map<String, Object> line = new LinkedHashMap<>();
          line.put("id", l.id());
          if (grown.containsKey(l.id())) {
            line.put(PosCartLine.QUANTITY.name(), grown.get(l.id()).toPlainString());
          }
          lines.add(line);
        }
        for (Map<String, Object> l : added) {
          l.put(PosCartLine.QUANTITY.name(), ((BigDecimal) l.get(PosCartLine.QUANTITY.name()))
              .toPlainString());
          lines.add(l);
        }
        Map<String, Object> patch = body(cart.version(), lines);
        if (cart.customerId() == null) {
          List<Long> receiptLines = asks.stream().map(ReturnAsk::lineId).filter(Objects::nonNull).toList();
          loadOriginals.execute(uow, new LoadReturnOriginalsOperation.Input(rc.companyId(), receiptLines)).values()
              .stream().map(OriginalLine::invoicedCustomerId)
              .filter(c -> c != null && c != till.register().walkInCustomerId()).findFirst()
              .ifPresent(c -> patch.put(PosCart.CUSTOMER_ID.name(), c));
        }
        List<FieldError> w = save(uow, rc, id, patch);
        checkApprovals(uow, rc, till, id, linesBefore, before, form.approval());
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
   * POST /pos/carts/{id}/price-adjustments {"lines": [{lineId}], version,
   * approval} (§33.10, §33.15 step 5c): the drop in price of sale lines of
   * completed receipts credited in the register's open cart, as
   * PRICE_ADJUSTMENT lines, beside its sales and returns if any. A line
   * already adjusted in the cart stays as it is (priced again). Saved as a
   * PATCH (CartReturns prices them: what remains of each line brought down to
   * today's price for each unit still held), then checkApprovals. 409 as
   * PATCH; 422 lines[i].returnOfLineId PRICE_ADJUSTMENT_EXPIRED (params
   * receiptNo, days), NOT_RETURNABLE, NOTHING_HELD, NO_PRICE_DROP (params
   * paid, price), NOT_PRICED; 403 PERMISSION_DENIED (pos.price.adjust)
   * without an approval; 422 approval: INVALID_APPROVAL.
   */
  public Map<String, Object> priceAdjustments(RequestContext rc, String deviceKey, long id, JsonNode body) {
    CartForms.PriceAdjustments form = CartForms.priceAdjustments(body);
    List<FieldError> warnings = withCurrent(rc, id, () -> uowFactory.execute(uow -> {
      try {
        Till till = tills.till(uow, rc, deviceKey, false);
        StoredCart cart = editable(uow, rc, till, id);
        checkVersion(cart, form.version());
        CartState before = state(uow, rc, id);
        Before linesBefore = before(uow, rc, id);
        Set<Long> adjusted = new HashSet<>();
        linesBefore.returns().stream().filter(ReturnLine::isAdjustment)
            .forEach(l -> adjusted.add(l.returnOfLineId()));
        List<Map<String, Object>> lines = new ArrayList<>();
        for (CartLine l : loadLines.execute(uow, new LoadCartLinesOperation.Input(rc.companyId(), id))) {
          lines.add(new LinkedHashMap<>(Map.of("id", l.id())));
        }
        for (Long lineId : form.lineIds()) {
          if (adjusted.add(lineId)) {
            Map<String, Object> line = new LinkedHashMap<>();
            line.put(PosCartLine.LINE_KIND.name(), LineKind.PRICE_ADJUSTMENT.name());
            line.put(PosCartLine.RETURN_OF_LINE_ID.name(), lineId);
            lines.add(line);
          }
        }
        List<FieldError> w = save(uow, rc, id, body(cart.version(), lines));
        checkApprovals(uow, rc, till, id, linesBefore, before, form.approval());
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
   * A line of the returns route resolved: the sale line, or without a receipt
   * the product and its unit (the code's, else the sales unit).
   */
  private record ReturnAsk(Long lineId, Long productId, Long unitOfMeasureId, BigDecimal quantity,
      Long locationId) {

    /** The same line sold; without a receipt the same product in the same unit. */
    boolean sameAs(Long returnOfLineId, Long product, Long unit) {
      return lineId != null ? lineId.equals(returnOfLineId)
          : returnOfLineId == null && productId.equals(product) && unitOfMeasureId.equals(unit);
    }
  }

  /**
   * The returns route's lines with their product found: a code is a barcode
   * (its quantity multiplies) or a product number (422 lines[i].code
   * UNKNOWN_CODE); a productId one of the company's (422 lines[i].productId
   * NOT_FOUND). A product priced in another currency is the cart's rules'
   * NOT_PRICED.
   */
  private List<ReturnAsk> asks(UnitOfWork uow, RequestContext rc, List<CartForms.Return> lines) {
    Validation v = Validation.check();
    List<ReturnAsk> out = new ArrayList<>();
    Set<Long> named = new HashSet<>();
    lines.stream().filter(r -> r.productId() != null).forEach(r -> named.add(r.productId()));
    Map<Long, ProductInfo> products = named.isEmpty() ? Map.of() : items.products(uow, rc.companyId(), named);
    for (int i = 0; i < lines.size(); i++) {
      CartForms.Return r = lines.get(i);
      if (!r.noReceipt()) {
        out.add(new ReturnAsk(r.lineId(), null, null, r.quantity(), r.locationId()));
      } else if (r.code() != null) {
        CodeMatch m = items.findByCode(uow, rc.companyId(), r.code()).orElse(null);
        if (m == null) {
          v.add("lines[" + i + "].code", "UNKNOWN_CODE", "no product has the code " + r.code(),
              Validation.params("code", r.code()));
        } else {
          out.add(new ReturnAsk(null, m.productId(), m.unitOfMeasureId(), r.quantity().multiply(m.quantity()),
              r.locationId()));
        }
      } else if (!products.containsKey(r.productId())) {
        v.add("lines[" + i + "].productId", "NOT_FOUND", "no product " + r.productId());
      } else {
        out.add(new ReturnAsk(null, r.productId(), products.get(r.productId()).salesUnitId(), r.quantity(),
            r.locationId()));
      }
    }
    v.throwIfInvalid();
    return out;
  }

  // ---- post-voids (§33.10, §33.15 step 5b) ----

  /**
   * POST /pos/receipts/{id}/post-void {reasonCode, approval}: a completed
   * receipt undone. Opens the register's cart with every sale line of the
   * receipt brought back whole as a RETURN line, its customer the receipt's
   * cart's, marked postVoidOfId; its lines no longer change (409
   * POST_VOID_LOCKED), it is refunded exactly to the receipt's tenders
   * (PosCheckoutService) and completed as any return. Only on the receipt's
   * own register while the session it was completed in is open (409
   * OTHER_REGISTER, SESSION_CLOSED: after the close it is a return); not of a
   * receipt that brought goods back itself (409 NOT_A_SALE), nor once a line
   * of it was brought back by a cart that isn't voided, another post-void
   * included (409 ALREADY_RETURNED). pos.transaction.postVoid, or an
   * approval by an employee whose POS role gives it (403 PERMISSION_DENIED
   * without; 422 approval: INVALID_APPROVAL), recorded as
   * postVoidApprovedByEmployeeId; reasonCode an enabled VOID reason code (422
   * REQUIRED, UNKNOWN_REASON_CODE). 404 NOT_FOUND; 409 CART_ALREADY_OPEN,
   * NO_OPEN_SESSION. Answers as POST /pos/carts, 201.
   */
  public Map<String, Object> postVoid(RequestContext rc, String deviceKey, long receiptId, JsonNode body) {
    CartForms.PostVoid form = CartForms.postVoid(body);
    long id;
    List<FieldError> warnings;
    try {
      Saved saved = uowFactory.execute(uow -> {
        Till till = tills.till(uow, rc, deviceKey, true);
        long sessionId = tills.openSession(uow, rc, till.register(), false).id();
        refuseOpenCart(uow, rc, till);
        PostVoidOriginal original = lockOriginal.execute(uow, new LockPostVoidOriginalOperation.Input(
            rc.companyId(), receiptId)).filter(o -> o.storeId() == till.register().storeId())
            .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Receipt " + receiptId + " not found"));
        if (original.registerId() != till.register().id()) {
          throw new ConflictException("OTHER_REGISTER", "Receipt " + original.receiptNo()
              + " was completed on another register: post-void it there, or take it back as a return");
        }
        if (original.sessionId() != sessionId) {
          throw new ConflictException("SESSION_CLOSED", "The session receipt " + original.receiptNo()
              + " was completed in is closed: take it back as a return");
        }
        if (original.accountPayment()) {
          throw new ConflictException("ACCOUNT_PAYMENT_RECEIPT", "Receipt " + original.receiptNo()
              + " took a payment on account: only a sale is post-voided");
        }
        if (original.customerOrder()) { // §33.15 steps 9d1, 9d2: cancelling an order comes with 9f
          throw new ConflictException("ORDER_RECEIPT", "Receipt " + original.receiptNo()
              + " took a customer order or a deposit on one: only a sale is post-voided");
        }
        if (original.hasReturns()) {
          throw new ConflictException("NOT_A_SALE", "Receipt " + original.receiptNo()
              + " brought goods back: only a sale is post-voided");
        }
        if (original.returnedBefore()) {
          throw new ConflictException("ALREADY_RETURNED", "A line of receipt " + original.receiptNo()
              + " is already brought back: take the rest back as a return");
        }
        Long approvedBy = approvals.requireOrApprove(uow, rc, till, POST_VOID, form.approval());
        Reason reason = pricing.reasons(uow, rc.companyId(), Set.of(form.reasonCode())).get(form.reasonCode());
        if (reason == null || !reason.isEnabled() || reason.kind() != ReasonKind.VOID) {
          Validation v = Validation.check();
          v.add("reasonCode", "UNKNOWN_REASON_CODE", "no enabled VOID reason code " + form.reasonCode(),
              Validation.params("code", form.reasonCode(), "kind", ReasonKind.VOID.name()));
          v.throwIfInvalid();
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(PosCart.STORE_ID.name(), till.register().storeId());
        fields.put(PosCart.REGISTER_ID.name(), till.register().id());
        fields.put(PosCart.SESSION_ID.name(), sessionId);
        fields.put(PosCart.OPENED_BY_EMPLOYEE_ID.name(), tills.employee(rc));
        if (original.customerId() != null) {
          fields.put(PosCart.CUSTOMER_ID.name(), original.customerId());
        }
        List<Map<String, Object>> lines = new ArrayList<>();
        for (PosReturnRepository.ReceiptLine l : original.lines()) {
          Map<String, Object> line = new LinkedHashMap<>();
          line.put(PosCartLine.LINE_KIND.name(), LineKind.RETURN.name());
          line.put(PosCartLine.RETURN_OF_LINE_ID.name(), l.id());
          line.put(PosCartLine.QUANTITY.name(), l.quantity().toPlainString());
          lines.add(line);
        }
        fields.put(CartCalculationService.LINES, lines);
        Saved s = documents.createSaved(uow, rc, document, fields);
        StoredCart cart = findCart.execute(uow, FindCartOperation.Input.byId(rc.companyId(), s.id(), true))
            .orElseThrow();
        changeStatus.execute(uow, change(rc, cart, Change.MARK_OPEN));
        markPostVoid.execute(uow, new MarkPostVoidOperation.Input(new PosReturnRepository.PostVoidMark(
            rc.companyId(), s.id(), original.id(), original.receiptNo(), form.reasonCode(), approvedBy,
            clock.instant(), rc.userId()), rc.requestId()));
        return s;
      });
      id = saved.id();
      warnings = saved.warnings();
    } finally {
      if (form.approval() != null) {
        form.approval().wipe();
      }
    }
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
      StoredCart cart = editable(uow, rc, tills.till(uow, rc, deviceKey, false), id); // a post-void waits for none
      checkVersion(cart, form.version());
      if (cart.isQuote()) {
        throw new ConflictException("CART_IS_QUOTE", "The cart is a quote: save the quote instead");
      }
      if (cart.lines() == 0 && !cart.isAccountPayment() && !cart.isOrderPayment() && !cart.isPickup()
          && !cart.isChange()) {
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
   * POST /pos/carts/{id}/resume {approval}: a suspended cart of the store, or a saved
   * quote of any store (§33.15 step 9c: it moves to this one), becomes the
   * till's register's open cart, in its open session (409 NO_OPEN_SESSION,
   * CART_ALREADY_OPEN, CART_NOT_SUSPENDED), priced again at today's prices,
   * but for a quote's quoted lines. A price that dropped since can make a
   * discount ask for an approval again: 422 APPROVAL_REQUIRED, the cart
   * still suspended, until the request comes with one.
   */
  public Map<String, Object> resume(RequestContext rc, String deviceKey, long id, JsonNode body) {
    TillApprovals.Approval approval = CartForms.resume(body);
    try {
      return resume(rc, deviceKey, id, approval);
    } finally {
      if (approval != null) {
        approval.wipe();
      }
    }
  }

  private Map<String, Object> resume(RequestContext rc, String deviceKey, long id,
      TillApprovals.Approval approval) {
    List<FieldError> warnings = uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, true);
      long sessionId = tills.openSession(uow, rc, till.register(), false).id();
      refuseOpenCart(uow, rc, till);
      StoredCart cart = ofStoreOrQuote(uow, rc, till, id, true);
      if (cart.status() != TransactionStatus.SUSPENDED && cart.status() != TransactionStatus.QUOTE) {
        throw (ConflictException) new ConflictException("CART_NOT_SUSPENDED", "The cart is " + cart.status()
            + ", not suspended").param("status", cart.status().name());
      }
      changeStatus.execute(uow, new ChangeCartStatusOperation.Input(rc.companyId(), cart, Change.RESUME,
          till.register().id(), sessionId, null, null, null, null, clock.instant(), rc.userId(), rc.requestId(),
          till.register().storeId(), null, null));
      // a save with every line as it is: priced again on today's date
      StoredCart resumed = findCart.execute(uow, FindCartOperation.Input.byId(rc.companyId(), id, true))
          .orElseThrow();
      List<Map<String, Object>> lines = new ArrayList<>();
      for (CartLine l : loadLines.execute(uow, new LoadCartLinesOperation.Input(rc.companyId(), id))) {
        lines.add(Map.of("id", l.id()));
      }
      CartState before = state(uow, rc, id);
      List<FieldError> w = save(uow, rc, id, body(resumed.version(), lines));
      checkApprovals(uow, rc, till, id, null, before, approval); // what was saved stays: an override at a higher list price too
      return w;
    });
    return answer(rc, id, warnings);
  }

  /**
   * POST /pos/carts/{id}/void {reasonCode, note, version}: the register's
   * open cart, a suspended one of the store, or a saved quote of any store
   * (§33.15 step 9c), voided for good. A cart with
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
      StoredCart cart = ofStoreOrQuote(uow, rc, till, id, true);
      if (cart.status() == TransactionStatus.OPEN) {
        onThisRegister(till, cart);
      } else if (cart.status() != TransactionStatus.SUSPENDED && cart.status() != TransactionStatus.QUOTE) {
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
      if (cart.isPickup() || cart.isChange()) { // §33.15 steps 9e, 9f1: its lines back to their order
        releasePickup.execute(uow, new ReleasePickupLinesOperation.Input(rc.companyId(), id, clock.instant(),
            rc.userId()));
      }
      return null;
    }));
    return answer(rc, id, List.of());
  }

  // ---- quotes (§33.8, §33.15 step 9c) ----

  /**
   * POST /pos/carts/{id}/quote {note, version}: the register's open cart,
   * marked as a quote (409 NOT_A_QUOTE otherwise) and with lines (409
   * EMPTY_CART), saved: its number when it has none yet (pos.quote, its
   * store's series), the status QUOTE, when, by whom and the session's
   * business date; its sale lines not quoted yet are quoted on that date. It
   * leaves the register, which may start another cart. Print it with POST
   * /pos/carts/{id}/receipts.
   */
  public Map<String, Object> saveQuote(RequestContext rc, String deviceKey, long id, JsonNode body) {
    CartForms.Suspend form = CartForms.suspend(body);
    withCurrent(rc, id, () -> uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      StoredCart cart = editable(uow, rc, till, id);
      checkVersion(cart, form.version());
      if (!cart.isQuote()) {
        throw new ConflictException("NOT_A_QUOTE", "The cart isn't marked as a quote: switch it to a quote first");
      }
      if (cart.lines() == 0) {
        throw new ConflictException("EMPTY_CART", "The cart has no lines: void it instead");
      }
      LocalDate quotedOn = tills.openSession(uow, rc, till.register(), false).businessDate();
      String quoteNo = cart.quoteNo() != null ? cart.quoteNo()
          : numbers.next(uow, NumberRequest.of(rc.companyId(), QUOTE_TYPE)
              .param(QUOTE_STORE, String.valueOf(cart.storeId())));
      changeStatus.execute(uow, new ChangeCartStatusOperation.Input(rc.companyId(), cart, Change.QUOTE, null,
          null, tills.employee(rc), null, form.note() != null ? form.note() : cart.note(), null, clock.instant(),
          rc.userId(), rc.requestId(), null, quoteNo, quotedOn));
      return null;
    }));
    return answer(rc, id, List.of());
  }

  /**
   * GET /pos/carts/quotes?quoteNo=&customerId=&from=&to=&limit=: the
   * company's saved quotes, every store's, newest first: {data, complete}.
   */
  public Map<String, Object> quotes(RequestContext rc, String deviceKey,
      java.util.function.Function<String, String> query) {
    PosCartRepository.QuoteQuery q = ReceiptForms.quotes(rc.companyId(), query);
    return uowFactory.executeReadOnly(uow -> {
      tills.till(uow, rc, deviceKey, false);
      List<PosCartRepository.QuoteRow> found = listQuotes.execute(uow, q);
      boolean complete = found.size() <= q.limit();
      List<PosCartRepository.QuoteRow> rows = complete ? found : found.subList(0, q.limit());
      Set<Long> ids = new HashSet<>();
      rows.forEach(r -> {
        if (r.quotedByEmployeeId() != null) {
          ids.add(r.quotedByEmployeeId());
        }
      });
      Map<Long, Employee> employees = ids.isEmpty() ? Map.of() : staff.employees(uow, rc.companyId(), ids);
      List<QuoteView> data = rows.stream().map(r -> new QuoteView(r.id(), r.quoteNo(),
          new DrawerViews.Ref(r.storeId(), r.storeCode(), null), r.customerId() == null ? null
              : new CustomerRef(r.customerId(), r.customerNo(), r.customerName()),
          r.note(), DrawerViews.money(r.total()), r.lines(), r.quotedOn(), r.quotedAt(),
          r.quotedByEmployeeId() == null ? null : DrawerViews.employee(employees, r.quotedByEmployeeId())))
          .toList();
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("data", data);
      out.put("complete", complete);
      return out;
    });
  }

  /** 409 CART_IS_QUOTE: a quote is saved and printed, not paid (§33.15 step 9c). */
  static void refuseQuote(StoredCart cart) {
    if (cart.isQuote()) {
      throw new ConflictException("CART_IS_QUOTE", "The cart is a quote: switch it back to a sale to take payment");
    }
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
    Map<Long, ProductUnits> units = productIds.isEmpty() ? Map.of()
        : items.units(uow, rc.companyId(), productIds);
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
      UnitInfo unit = Optional.ofNullable(units.get(p.id())).flatMap(u -> u.unit(m.unitOfMeasureId()))
          .orElse(null);
      if (unit == null || !unit.isSellable()) {
        rejected.add(new FieldError(at + ".code", "NOT_SELLABLE", "product " + p.productNo()
            + " isn't sold in the unit of code " + s.code(), Map.of("productNo", p.productNo(), "code", s.code())));
        continue;
      }
      if (!unit.isEnabled()) {
        rejected.add(new FieldError(at + ".code", "UNIT_DISABLED", "unit " + unit.code() + " is disabled",
            Map.of("code", unit.code())));
        continue;
      }
      BigDecimal quantity = s.quantity().multiply(m.quantity());
      if (!unit.fits(quantity)) {
        rejected.add(new FieldError(at + ".quantity", "TOO_MANY_DECIMALS", "must have at most "
            + unit.decimals() + " decimals in " + unit.code(), Map.of("scale", unit.decimals(), "code",
                unit.code())));
        continue;
      }
      long unitId = unit.unitOfMeasureId();
      CartLine same = stored.stream().filter(l -> l.kind() == LineKind.SALE && l.productId() == p.id()
          && l.unitOfMeasureId() == unitId && l.salesStaffId() == null && !l.pastPrice()
          && l.replacesOrderLineId() == null)
          .findFirst().orElse(null);
      if (same != null) {
        quantities.merge(same.id(), same.quantity().add(quantity), (old, ignored) -> old.add(quantity));
        continue;
      }
      Map<String, Object> line = added.stream().filter(l -> Long.valueOf(p.id()).equals(l.get("productId"))
          && Long.valueOf(unitId).equals(l.get("unitOfMeasureId"))).findFirst().orElse(null);
      if (line != null) {
        line.put("quantity", ((BigDecimal) line.get("quantity")).add(quantity));
        continue;
      }
      line = new LinkedHashMap<>();
      line.put("productId", p.id());
      line.put("unitOfMeasureId", unitId);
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

  // ---- returns, price adjustments and past prices (§33.10, §33.15 steps 5a to 5c) ----

  /**
   * The lines a save's approvals compare with: the cart's RETURN and
   * PRICE_ADJUSTMENT lines and its sale lines at a past price, before it.
   */
  private record Before(List<ReturnLine> returns, List<PastPriceLine> pastPrices) {

    static final Before EMPTY = new Before(List.of(), List.of());
  }

  private Before before(UnitOfWork uow, RequestContext rc, long id) {
    return new Before(returnLines(uow, rc, id), pastPriceLines(uow, rc, id));
  }

  private List<ReturnLine> returnLines(UnitOfWork uow, RequestContext rc, long id) {
    return loadReturns.execute(uow, new LoadReturnLinesOperation.Input(rc.companyId(), id));
  }

  private List<PastPriceLine> pastPriceLines(UnitOfWork uow, RequestContext rc, long id) {
    return loadPastPrices.execute(uow, new LoadPastPriceLinesOperation.Input(rc.companyId(), id));
  }

  // ---- approvals: returns, prices and limits (§33.10, §32.7, §33.15 steps 4f, 5a to 5c) ----

  /**
   * What a save's lines need: the RETURN lines added or grown and the
   * PRICE_ADJUSTMENT lines added, with the permissions the cashier lacks for
   * them; the sale lines given a past price or another date (dated), those
   * that lost theirs (undated), and whether the cashier lacks
   * pos.price.historical.
   */
  private record ReturnsNeed(List<ReturnLine> grown, List<String> creditsMissing, List<PastPriceLine> dated,
      List<Long> undated, boolean historicalMissing) {

    static final ReturnsNeed NONE = new ReturnsNeed(List.of(), List.of(), List.of(), List.of(), false);

    List<String> missing() {
      List<String> out = new ArrayList<>(creditsMissing);
      if (historicalMissing) {
        out.add(PRICE_HISTORICAL);
      }
      return out;
    }
  }

  /** What a save asks of the limits: each subject's approver if nobody approves now, and those beyond mine. */
  private record LimitsNeed(Map<Subject, Long> wanted, List<Subject> asking, Limits mine) {
  }

  /**
   * After a save of the cart, in its transaction: what it needs approved,
   * checked against one approval (an exchange may need both: §33.15 step
   * 5b; TillApprovals.approver uses the approval up).
   *
   * <p>
   * Returns: each RETURN line added, or whose quantity grew, needs
   * pos.return.make with a receipt, pos.return.late too when that receipt is
   * past the store's return days (its business date + return days before the
   * session's), pos.return.noReceipt without one. A PRICE_ADJUSTMENT line
   * added needs pos.price.adjust, within the store's price adjustment days
   * of its receipt (422 lines[i].returnOfLineId PRICE_ADJUSTMENT_EXPIRED
   * otherwise, params receiptNo and days). A sale line given a past price,
   * or another date, needs pos.price.historical (§33.15 step 5c). Limits:
   * what each line and the cart ask (CartLimits) against the cashier's POS
   * role's limits; what asks nothing, no more than it did when saved
   * (keeping its approver), or what the cashier's limits cover passes.
   *
   * <p>
   * Without an approval: 403 PERMISSION_DENIED for a permission lacking,
   * then 422 APPROVAL_REQUIRED on each field asking too much (params what,
   * value, limit; no figures below cost). With one, a single approver must
   * hold every permission lacking, and pos.sale.make and limits covering
   * what is asked (422 approval: INVALID_APPROVAL; APPROVER_LIMIT_EXCEEDED,
   * param employeeNo, with APPROVAL_REQUIRED on what they don't cover). Then
   * each approver is written where it changed (a return or adjustment line
   * grown takes the approver when the cashier lacked something for the
   * credits, else none; a line that shrank or stayed keeps its own; a past
   * price newly dated takes the approver when the cashier lacked
   * pos.price.historical, else none, and one undated loses it), and an
   * approval given is audited once, with the permissions and fields it
   * approved. An approval with nothing to approve is ignored, unchecked.
   *
   * @param linesBefore the cart's credit and past price lines before the
   *                    save; null: the save changes none (a scan, a resume)
   * @param before      the cart before the save; null for a new one
   */
  private void checkApprovals(UnitOfWork uow, RequestContext rc, Till till, long id, Before linesBefore,
      CartState before, TillApprovals.Approval approval) {
    try {
      ReturnsNeed returns = returnsNeed(uow, rc, till, id, linesBefore);
      LimitsNeed limits = limitsNeed(uow, rc, till, id, before);
      List<String> missing = returns.missing();
      if (approval == null) {
        missing.forEach(p -> approvals.requireOrApprove(uow, rc, till, p, null)); // 403 PERMISSION_DENIED
        if (!limits.asking().isEmpty()) {
          Validation v = Validation.check();
          limits.asking().forEach(s -> s.beyond(limits.mine()).forEach(a -> v.add(a.path(), "APPROVAL_REQUIRED",
              "is above your limit: an approval is needed", CartLimits.params(a, limits.mine()))));
          v.throwIfInvalid();
        }
      }
      Long approverId = null;
      List<String> approved = new ArrayList<>();
      if (!missing.isEmpty() || !limits.asking().isEmpty()) {
        String first = missing.isEmpty() ? PosService.SIGN_IN : missing.get(0);
        StaffApi.PosEmployee approver = approvals.approver(uow, till, rc.companyId(), approval, first);
        if (!approver.permissions().containsAll(missing)
            || !limits.asking().isEmpty() && !approver.permissions().contains(PosService.SIGN_IN)) {
          throw TillApprovals.invalid();
        }
        Validation v = Validation.check();
        for (Subject s : limits.asking()) {
          s.beyond(approver.limits()).forEach(a -> v.add(a.path(), "APPROVAL_REQUIRED",
              "is above the approver's limit too", CartLimits.params(a, approver.limits())));
        }
        if (!v.isValid()) {
          v.add(TillApprovals.FIELD, "APPROVER_LIMIT_EXCEEDED", approver.employeeNo()
              + "'s limits don't cover it", Validation.params("employeeNo", approver.employeeNo()));
          v.throwIfInvalid();
        }
        approverId = approver.id();
        approved.addAll(missing);
        for (Subject s : limits.asking()) {
          limits.wanted().put(s, approverId);
          s.beyond(limits.mine()).forEach(a -> approved.add(a.path()));
        }
      }
      Map<Long, Long> lines = new LinkedHashMap<>();
      Long returnsApprover = returns.creditsMissing().isEmpty() ? null : approverId;
      for (ReturnLine l : returns.grown()) {
        if (!Objects.equals(l.approvedByEmployeeId(), returnsApprover)) {
          lines.put(l.id(), returnsApprover);
        }
      }
      Map<Long, Long> pastPrices = new LinkedHashMap<>();
      Long historicalApprover = returns.historicalMissing() ? approverId : null;
      for (PastPriceLine l : returns.dated()) {
        if (!Objects.equals(l.approvedByEmployeeId(), historicalApprover)) {
          pastPrices.put(l.id(), historicalApprover);
        }
      }
      returns.undated().forEach(lineId -> pastPrices.put(lineId, null));
      boolean cartChanged = false;
      Long cartApprover = null;
      for (Map.Entry<Subject, Long> e : limits.wanted().entrySet()) {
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
      if (!lines.isEmpty() || !pastPrices.isEmpty() || cartChanged || approverId != null) {
        setApprovers.execute(uow, new SetCartApproversOperation.Input(rc.companyId(), id, lines, cartChanged,
            cartApprover, approverId, approved, clock.instant(), rc.userId(), rc.requestId(), pastPrices));
      }
    } finally {
      if (approval != null) {
        approval.wipe();
      }
    }
  }

  /**
   * The credit lines a save added or grew and the past prices it set, and
   * the permissions the cashier lacks for them. A price adjustment added past
   * its receipt's window is refused here (PRICE_ADJUSTMENT_EXPIRED).
   */
  private ReturnsNeed returnsNeed(UnitOfWork uow, RequestContext rc, Till till, long id, Before before) {
    if (before == null) {
      return ReturnsNeed.NONE;
    }
    Map<Long, BigDecimal> was = new HashMap<>();
    before.returns().forEach(l -> was.put(l.id(), l.quantity()));
    List<ReturnLine> grown = returnLines(uow, rc, id).stream().filter(l -> !was.containsKey(l.id())
        || !l.isAdjustment() && l.quantity().compareTo(was.get(l.id())) > 0).toList();
    Map<Long, LocalDate> datedBefore = new HashMap<>();
    before.pastPrices().forEach(l -> datedBefore.put(l.id(), l.priceDate()));
    List<PastPriceLine> pastNow = pastPriceLines(uow, rc, id);
    List<PastPriceLine> dated = pastNow.stream().filter(l -> !l.priceDate().equals(datedBefore.get(l.id())))
        .toList();
    Set<Long> stillDated = new HashSet<>();
    pastNow.forEach(l -> stillDated.add(l.id()));
    List<Long> undated = before.pastPrices().stream().filter(l -> !stillDated.contains(l.id())
        && l.approvedByEmployeeId() != null).map(PastPriceLine::id).toList();
    if (grown.isEmpty() && dated.isEmpty() && undated.isEmpty()) {
      return ReturnsNeed.NONE;
    }
    Set<String> needed = new java.util.LinkedHashSet<>();
    List<Long> named = grown.stream().filter(l -> !l.noReceipt()).map(ReturnLine::returnOfLineId).distinct()
        .toList();
    if (!named.isEmpty()) {
      Map<Long, OriginalLine> originals = loadOriginals.execute(uow, new LoadReturnOriginalsOperation.Input(
          rc.companyId(), named));
      LocalDate today = tills.openSession(uow, rc, till.register(), false).businessDate();
      List<ReturnLine> returned = grown.stream().filter(l -> !l.noReceipt() && !l.isAdjustment()).toList();
      if (!returned.isEmpty()) {
        needed.add(RETURN);
        int days = findReturnDays.execute(uow, new FindReturnDaysOperation.Input(rc.companyId(),
            till.register().storeId())).orElse(0);
        if (returned.stream().map(l -> originals.get(l.returnOfLineId())).anyMatch(o -> o != null
            && o.businessDate() != null && o.businessDate().plusDays(days).isBefore(today))) {
          needed.add(RETURN_LATE);
        }
      }
      List<ReturnLine> adjustments = grown.stream().filter(ReturnLine::isAdjustment).toList();
      if (!adjustments.isEmpty()) {
        int days = findAdjustmentDays.execute(uow, new FindPriceAdjustmentDaysOperation.Input(rc.companyId(),
            till.register().storeId())).orElse(0);
        Validation v = Validation.check();
        for (ReturnLine l : adjustments) {
          OriginalLine o = originals.get(l.returnOfLineId());
          if (o != null && o.businessDate() != null && o.businessDate().plusDays(days).isBefore(today)) {
            v.add(CartCalculationService.LINES + "[" + (l.lineNo() - 1) + "]."
                + PosCartLine.RETURN_OF_LINE_ID.name(), "PRICE_ADJUSTMENT_EXPIRED", "receipt "
                + o.receiptNo() + " is more than " + days + " days old: its price is no longer adjusted",
                Validation.params("receiptNo", o.receiptNo(), "days", days));
          }
        }
        v.throwIfInvalid();
        needed.add(PRICE_ADJUST);
      }
    }
    if (grown.stream().anyMatch(ReturnLine::noReceipt)) {
      needed.add(RETURN_NO_RECEIPT);
    }
    return new ReturnsNeed(grown, needed.stream().filter(p -> !rc.hasPermission(p)).toList(), dated, undated,
        !dated.isEmpty() && !rc.hasPermission(PRICE_HISTORICAL));
  }

  private CartState state(UnitOfWork uow, RequestContext rc, long id) {
    return loadLimits.execute(uow, new LoadCartLimitStateOperation.Input(rc.companyId(), id)).orElseThrow();
  }

  /**
   * What each sale line and the cart ask of the limits after a save
   * (CartLimits), and which of it needs an approval: not what asks nothing,
   * no more than when saved (it keeps its approver), or what the cashier's
   * limits cover.
   *
   * @param before the cart before the save; null for a new one
   */
  private LimitsNeed limitsNeed(UnitOfWork uow, RequestContext rc, Till till, long id, CartState before) {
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
    return new LimitsNeed(wanted, asking, mine);
  }

  // ---- checks ----

  /** A cart of the till's store, or a saved quote of any store (§33.15 step 9c); 404 NOT_FOUND otherwise. */
  private StoredCart ofStoreOrQuote(UnitOfWork uow, RequestContext rc, Till till, long id, boolean lock) {
    return findCart.execute(uow, FindCartOperation.Input.byId(rc.companyId(), id, lock))
        .filter(c -> c.storeId() == till.register().storeId() || c.status() == TransactionStatus.QUOTE)
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Cart " + id + " not found"));
  }

  /** A cart of the till's store (404 NOT_FOUND otherwise: another store's carts aren't this till's). */
  private StoredCart ofStore(UnitOfWork uow, RequestContext rc, Till till, long id, boolean lock) {
    return findCart.execute(uow, FindCartOperation.Input.byId(rc.companyId(), id, lock))
        .filter(c -> c.storeId() == till.register().storeId())
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Cart " + id + " not found"));
  }

  /**
   * The till's register's open cart, locked, to change: CART_NOT_OPEN,
   * CART_OF_ANOTHER_REGISTER, CART_HAS_PAYMENTS, POST_VOID_LOCKED (a
   * post-void brings back its receipt whole: pay it, or void it).
   */
  StoredCart editable(UnitOfWork uow, RequestContext rc, Till till, long id) {
    StoredCart cart = atTheTill(uow, rc, till, id);
    refusePayments(uow, rc, cart);
    refusePostVoid(cart);
    return cart;
  }

  private static void refusePostVoid(StoredCart cart) {
    if (cart.postVoidOfId() != null) {
      throw (ConflictException) new ConflictException("POST_VOID_LOCKED", "A post-void brings its receipt back "
          + "whole: refund it, or void it").param("postVoidOfId", cart.postVoidOfId());
    }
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

  /**
   * 409 CART_HAS_PAYMENTS (param count) once a payment is taken: the cart is
   * what was paid for; PAYMENT_PENDING while one is on the terminal.
   */
  private void refusePayments(UnitOfWork uow, RequestContext rc, StoredCart cart) {
    List<StoredPayment> payments = loadPayments.execute(uow, new LoadPaymentsOperation.Input(rc.companyId(),
        cart.id()));
    refusePending(payments);
    long approved = payments.stream().filter(p -> p.status() == PaymentStatus.APPROVED).count();
    if (approved > 0) {
      throw (ConflictException) new ConflictException("CART_HAS_PAYMENTS", "The cart has " + approved
          + " payment(s): void them before changing, suspending or voiding it").param("count", approved);
    }
  }

  /** 409 PAYMENT_PENDING (param paymentId) while the card terminal has a payment of the cart. */
  static void refusePending(List<StoredPayment> payments) {
    payments.stream().filter(p -> p.status() == PaymentStatus.PENDING).findFirst().ifPresent(p -> {
      throw (ConflictException) new ConflictException("PAYMENT_PENDING", "A card payment is on the terminal: wait "
          + "for it, or cancel it").param("paymentId", p.id());
    });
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

  static void checkVersion(StoredCart cart, Long version) {
    if (version != null && version != cart.version()) {
      throw new ConflictException("VERSION_CONFLICT", "The cart changed since it was read");
    }
  }

  // ---- answers ----

  Map<String, Object> answer(RequestContext rc, long id, List<FieldError> warnings) {
    Map<String, Object> out = new LinkedHashMap<>();
    Map<String, Object> cart = read(rc, id);
    out.put("cart", cart);
    out.put("checkout", uowFactory.executeReadOnly(uow -> CheckoutViews.of(
        new BigDecimal(String.valueOf(cart.get(PosCart.TOTAL.name()))),
        loadPayments.execute(uow, new LoadPaymentsOperation.Input(rc.companyId(), id)))));
    out.put("warnings", localizer.localize(warnings, rc.language()));
    return out;
  }

  /**
   * The cart as GET gives it, its customer always named: _refs leaves out
   * what the caller can't read, and a till may read no customer
   * (masterdata.customer.read is the back office's) but works on this one.
   */
  private Map<String, Object> read(RequestContext rc, long id) {
    Map<String, Object> cart = readLines(rc, id);
    String field = PosCart.CUSTOMER_ID.name();
    if (!(cart.get(field) instanceof Number customerId)
        || cart.get("_refs") instanceof Map<?, ?> named && named.containsKey(field)) {
      return cart;
    }
    uowFactory.executeReadOnly(uow -> customers.customer(uow, rc.companyId(), customerId.longValue())).ifPresent(c -> {
      Map<String, Object> ref = new LinkedHashMap<>();
      ref.put("id", c.id());
      ref.put("title", c.customerNo());
      ref.put("subtitle", c.name());
      if (!c.isEnabled()) {
        ref.put("disabled", true);
      }
      Map<String, Object> refs = new LinkedHashMap<>();
      if (cart.get("_refs") instanceof Map<?, ?> others) {
        others.forEach((k, v) -> refs.put(String.valueOf(k), v));
      }
      refs.put(field, ref);
      cart.put("_refs", refs);
    });
    return cart;
  }

  /**
   * The live cart with every line, products and payments; once completed or
   * voided, the finished transaction it became, in the same shape.
   */
  private Map<String, Object> readLines(RequestContext rc, long id) {
    try {
      return documents.read(rc, views.live(), id);
    } catch (ResourceNotFoundException e) {
      return documents.read(rc, views.finished(), id);
    }
  }

  /** A VERSION_CONFLICT carries the cart as it is now, for the till's conflict handling. */
  private <T> T withCurrent(RequestContext rc, long id, Supplier<T> work) {
    try {
      return work.get();
    } catch (ErpException e) {
      if ("VERSION_CONFLICT".equals(e.code()) && e.current() == null) {
        throw e.withCurrent(read(rc, id));
      }
      throw e;
    }
  }

  /**
   * A change cart's lines replacing order lines made those of {@code copies}
   * (§33.15 step 9f2): a line already replacing one of them is kept as it
   * is, one replacing a line no more asked is dropped, and one is added for
   * each line not yet replaced, a sale line at the line's price, discounts,
   * staff and source as taken. No approval is asked: the line's figures are
   * the order's, approved when it was taken; a later save changing them asks
   * as usual.
   */
  List<FieldError> syncReplacements(UnitOfWork uow, RequestContext rc, long id,
      List<PosCustomerOrderRepository.LineToCopy> copies) {
    return syncReplacements(uow, rc, id, copies, false);
  }

  /** As above; always: saved (calculated again) even when no line changes. */
  List<FieldError> syncReplacements(UnitOfWork uow, RequestContext rc, long id,
      List<PosCustomerOrderRepository.LineToCopy> copies, boolean always) {
    StoredCart cart = findCart.execute(uow, FindCartOperation.Input.byId(rc.companyId(), id, true)).orElseThrow();
    Set<Long> wanted = new HashSet<>();
    copies.forEach(c -> wanted.add(c.id()));
    Set<Long> present = new HashSet<>();
    List<Map<String, Object>> lines = new ArrayList<>();
    boolean changed = false;
    for (CartLine l : loadLines.execute(uow, new LoadCartLinesOperation.Input(rc.companyId(), id))) {
      if (l.replacesOrderLineId() != null && !wanted.contains(l.replacesOrderLineId())) {
        changed = true; // dropped
        continue;
      }
      if (l.replacesOrderLineId() != null) {
        present.add(l.replacesOrderLineId());
      }
      lines.add(new LinkedHashMap<>(Map.of("id", l.id())));
    }
    for (PosCustomerOrderRepository.LineToCopy c : copies) {
      if (present.contains(c.id())) {
        continue;
      }
      changed = true;
      Map<String, Object> line = new LinkedHashMap<>();
      line.put(PosCartLine.REPLACES_ORDER_LINE_ID.name(), c.id());
      line.put(PosCartLine.PRODUCT_ID.name(), c.productId());
      line.put(PosCartLine.UNIT_OF_MEASURE_ID.name(), c.unitOfMeasureId());
      line.put(PosCartLine.QUANTITY.name(), c.quantity().toPlainString());
      line.put(PosCartLine.LOCATION_ID.name(), c.sourceLocationId());
      putIfSet(line, PosCartLine.SALES_STAFF_ID.name(), c.salesStaffId());
      lines.add(line);
    }
    return changed || always ? save(uow, rc, id, body(cart.version(), lines)) : List.of();
  }

  /** How many lines of the cart are its own: not replacing a line of the order it changes. */
  long ownLines(UnitOfWork uow, RequestContext rc, long id) {
    return loadLines.execute(uow, new LoadCartLinesOperation.Input(rc.companyId(), id)).stream()
        .filter(l -> l.replacesOrderLineId() == null).count();
  }

  private static void putIfSet(Map<String, Object> map, String key, Object value) {
    if (value != null) {
      map.put(key, value);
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
