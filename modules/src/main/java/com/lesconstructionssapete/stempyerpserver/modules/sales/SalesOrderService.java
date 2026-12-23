package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Currency;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.OrderForPosting;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.OrderLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.CheckOrderPostedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.AddOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.CancelOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.CompleteOrderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LockOrderForPostingOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.MarkOrderLinesPostedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.PlaceOrderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.OrderLineToPlace;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.OrderToPlace;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.PlacedOrder;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.TaxExemption;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.PlacingLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.PlacingOrder;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.RateTotal;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxLine;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxRequest;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxResult;
import com.lesconstructionssapete.stempyerpserver.platform.entity.CurrencyResolver;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.shared.Money;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.DemandRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.LineDemand;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Want;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.DemandLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.OrderDemand;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindDefaultLocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindDefaultPaymentDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindInvoiceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCreditOriginalsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCreditedLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadOrderDemandOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.NumberRequest;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.modules.sales.events.CustomerOrderLinesPosted;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

/**
 * A back-office sales order's rules (docs/ARCHITECTURE.md §33.8, §33.15 step
 * 9b): priced, discounted and taxed as a draft invoice is (§28.4, §32.5),
 * through the invoice's rules on its own date (orderDate), with no due date
 * and no credit note. A new order is numbered from the sales.order series
 * when first saved, and leaves from the sales setup's default location.
 *
 * <p>
 * Reservations (§30.5): every save says what the order's inventory lines
 * want at its location (InventoryApi.demand, in the save's transaction, after
 * its lines are written); deleting it releases them. The allocation job
 * decides what each line gets; until its next run a changed line is PENDING.
 * The queue's place is when the order was taken (its created_at), so
 * changing a line keeps the order's place.
 */
public class SalesOrderService extends SalesInvoiceService {

  /** DocumentType key of sales order numbers, and the demand type of their reservations. */
  public static final String DOCUMENT_TYPE = "sales.order";
  static final String READ_PERMISSION = SalesModule.ORDER + ".read";
  static final String POST_PERMISSION = SalesModule.ORDER + ".post";
  static final String CLOSE_PERMISSION = SalesModule.ORDER + ".close";
  /** The longest close reason (posted_sales_orders.close_reason). */
  static final int MAX_REASON = 255;

  /**
   * What a posting made: the invoice of the lines that went out; {@code done}
   * when they were the order's last, so it moved to the posted orders; what
   * its customer order's deposits settled of it (§33.15 step 9e), and the
   * invoice as SalesApi gives it.
   */
  public record Posted(long invoiceId, String invoiceNo, BigDecimal total, List<Long> lineIds, boolean done,
      BigDecimal depositApplied, SalesApi.PostedSale sale) {
  }

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final ItemsApi items;
  private final InventoryApi inventory;
  private final DocumentNumbers numbers;
  private final LoadOrderDemandOperation loadDemand;
  private final CustomersApi customers;
  private final CurrencyResolver currencies;
  private final FindDefaultPaymentDaysOperation findDefaultPaymentDays;
  private final SalesPostingService posting;
  private final LockOrderForPostingOperation lockOrder;
  private final MarkOrderLinesPostedOperation markPosted;
  private final CheckOrderPostedOperation checkPosted;
  private final CompleteOrderOperation complete;
  private final PlaceOrderOperation placeOrder;
  private final CancelOrderLinesOperation cancelLines;
  private final AddOrderLinesOperation addLines;
  private final EventBus eventBus;
  private final TaxApi taxes;
  private final Clock clock;

  public SalesOrderService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, CustomersApi customers,
      ItemsApi items, PricingApi pricing, TaxApi taxes, CompanyApi company, FindInvoiceOperation findInvoice,
      StaffApi staff, InventoryApi inventory, FindDefaultLocationOperation findDefaultLocation,
      FindDefaultPaymentDaysOperation findDefaultPaymentDays, LoadCreditedLinesOperation loadCreditedLines,
      LoadCreditOriginalsOperation loadOriginals, DocumentNumbers numbers, LoadOrderDemandOperation loadDemand,
      CurrencyResolver currencies, SalesPostingService posting, LockOrderForPostingOperation lockOrder,
      MarkOrderLinesPostedOperation markPosted, CheckOrderPostedOperation checkPosted,
      CompleteOrderOperation complete, PlaceOrderOperation placeOrder, CancelOrderLinesOperation cancelLines,
      AddOrderLinesOperation addLines, EventBus eventBus, Clock clock) {
    this.addLines = addLines;
    super(customers, items, pricing, taxes, company, findInvoice, staff, inventory, findDefaultLocation,
        findDefaultPaymentDays, loadCreditedLines, loadOriginals, SalesOrder.ORDER_DATE.name(), false);
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.items = items;
    this.inventory = inventory;
    this.numbers = numbers;
    this.loadDemand = loadDemand;
    this.customers = customers;
    this.currencies = currencies;
    this.findDefaultPaymentDays = findDefaultPaymentDays;
    this.posting = posting;
    this.lockOrder = lockOrder;
    this.markPosted = markPosted;
    this.checkPosted = checkPosted;
    this.complete = complete;
    this.placeOrder = placeOrder;
    this.cancelLines = cancelLines;
    this.eventBus = eventBus;
    this.taxes = taxes;
    this.clock = clock;
  }

  // ---- record rules ----

  /**
   * Open and nothing posted yet: an order whose first lines posted no longer
   * changes (§33.15 step 9b2), as its lines' amounts and their shares of its
   * discount are what the invoices charged; what is left is posted later
   * or closed.
   */
  @Override
  public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return editable(uow, rc, row) ? Set.of() : Set.of(RecordRules.ALL);
  }

  @Override
  public boolean canUpdate(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return editable(uow, rc, row);
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return editable(uow, rc, row);
  }

  private boolean editable(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return open(row) && row.get(SalesOrder.CUSTOMER_ORDER_ID.name()) == null && !(row.get("id") instanceof Long id
        && checkPosted.execute(uow, new CheckOrderPostedOperation.Input(rc.companyId(), id)));
  }

  /** Its number, once the save passed its checks: the series allows gaps. */
  @Override
  public Map<String, Object> assignOnCreate(UnitOfWork uow, RequestContext rc, Map<String, Object> record) {
    return Map.of(SalesOrder.ORDER_NO.name(), numbers.next(uow, NumberRequest.of(rc.companyId(), DOCUMENT_TYPE)));
  }

  static boolean open(Map<String, Object> row) {
    return SalesOrderStatus.OPEN.name().equals(String.valueOf(row.get(SalesOrder.STATUS.name())));
  }

  // ---- calculate ----

  /** A new order without a date is dated the work date (§23.15 C13), then priced as an invoice. */
  @Override
  public void calculate(UnitOfWork uow, RequestContext rc, Draft draft) {
    if (draft.id().isEmpty() && draft.get(SalesOrder.ORDER_DATE.name()) == null) {
      draft.set(SalesOrder.ORDER_DATE.name(), rc.workDate());
    }
    super.calculate(uow, rc, draft);
  }

  // ---- reservations ----

  /**
   * After a save or a delete, in its transaction (EntityChanged on the
   * order, published once its lines are written): what the order wants now,
   * or nothing once it is gone. The order's row is locked by the save, so
   * two saves of one order don't interleave (InventoryApi.demand).
   */
  public void onChange(UnitOfWork uow, EntityChanged event) {
    RequestContext rc = new RequestContext(event.requestId(), event.userId(), event.companyId(), Set.of());
    if (event instanceof EntityChanged.Deleted) {
      inventory.release(uow, rc, DOCUMENT_TYPE, event.id());
      return;
    }
    demand(uow, rc, event.id());
  }

  /** What the order's lines not posted yet want now; nothing once it is gone. */
  private void demand(UnitOfWork uow, RequestContext rc, long orderId) {
    OrderDemand order = loadDemand.execute(uow, new LoadOrderDemandOperation.Input(rc.companyId(), orderId))
        .orElse(null);
    if (order == null) {
      inventory.release(uow, rc, DOCUMENT_TYPE, orderId);
      return;
    }
    Set<Long> productIds = new LinkedHashSet<>();
    order.lines().forEach(l -> productIds.add(l.productId()));
    Map<Long, ProductInfo> products = productIds.isEmpty() ? Map.of()
        : items.products(uow, rc.companyId(), productIds);
    DemandRequest request = DemandRequest.of(DOCUMENT_TYPE, orderId, order.orderNo(), order.createdAt());
    for (DemandLine l : order.lines()) {
      ProductInfo p = products.get(l.productId());
      if (p == null || !p.isInventory() || l.quantity().signum() <= 0) {
        continue; // a service, or nothing wanted
      }
      request = request.line(Want.of(l.lineId(), l.productId(), order.locationId(),
          UnitConversion.of(l.unitQuantity(), l.stockQuantity()).toStock(l.quantity())));
    }
    inventory.demand(uow, rc, request);
  }

  /**
   * Each inventory line's reservation (§30.5): what it wants in the stock
   * unit, what it holds, the backorder and its status. GET
   * /sales/orders/{id}/reservations.
   */
  public List<LineDemand> reservations(RequestContext rc, long orderId) {
    permissions.require(rc, READ_PERMISSION);
    return uowFactory.executeReadOnly(uow -> {
      if (loadDemand.execute(uow, new LoadOrderDemandOperation.Input(rc.companyId(), orderId)).isEmpty()) {
        throw new ResourceNotFoundException("NOT_FOUND", "salesOrder not found");
      }
      return inventory.demandLines(uow, rc.companyId(), DOCUMENT_TYPE, orderId);
    });
  }

  // ---- placed by a customer order (§33.15 step 9d1) ----

  /** SalesApi.placeOrder: written as the cart priced it, taxed here, numbered and reserved. */
  PlacedOrder place(UnitOfWork uow, RequestContext rc, OrderToPlace in) {
    long companyId = rc.companyId();
    if (in.placeOfSupply() == null) {
      throw new ConflictException("PLACE_OF_SUPPLY_REQUIRED", "the place of supply is needed to calculate the taxes");
    }
    if (in.lines().isEmpty()) {
      throw new IllegalArgumentException("An order placed has lines");
    }
    Currency currency = currencies.currency(uow, companyId, in.currencyId())
        .orElseThrow(() -> new IllegalStateException("Unknown currency " + in.currencyId()));
    List<TaxLine> taxLines = new ArrayList<>();
    Money subtotal = Money.zero(currency);
    Money lineDiscounts = Money.zero(currency);
    Money orderDiscounts = Money.zero(currency);
    for (int i = 0; i < in.lines().size(); i++) {
      OrderLineToPlace l = in.lines().get(i);
      Money amount = Money.of(l.lineAmount(), currency);
      Money share = Money.of(nz(l.orderDiscountAmount()), currency);
      Money gross = Money.of(l.quantity().multiply(l.unitPrice()), currency).rounded();
      subtotal = subtotal.plus(amount);
      orderDiscounts = orderDiscounts.plus(share);
      lineDiscounts = lineDiscounts.plus(gross.minus(amount.plus(share)));
      if (l.taxCategoryCode() != null) {
        taxLines.add(new TaxLine(String.valueOf(i), amount, l.taxCategoryCode()));
      }
    }
    Set<TaxKind> exempt = in.taxExemption() != null && in.taxExemption().code() != null
        ? taxes.exemption(uow, companyId, in.taxExemption().code()).map(TaxApi.Exemption::kinds).orElse(Set.of())
        : Set.of();
    Map<TaxKind, Money> byKind = new EnumMap<>(TaxKind.class);
    Map<Integer, Money> lineTax = new HashMap<>();
    Money taxTotal = Money.zero(currency);
    if (!taxLines.isEmpty()) {
      TaxResult result = taxes.calculate(uow, companyId,
          new TaxRequest(in.orderDate(), in.placeOfSupply(), currency, taxLines, exempt));
      taxTotal = result.taxTotal();
      for (RateTotal rate : result.rates()) {
        byKind.merge(rate.rate().kind(), rate.tax(), Money::plus);
      }
      result.lines().forEach(t -> lineTax.put(Integer.parseInt(t.key()), t.taxTotal()));
    }
    Money zero = Money.zero(currency);
    String orderNo = numbers.next(uow, NumberRequest.of(companyId, DOCUMENT_TYPE));
    TaxExemption exemption = in.taxExemption();
    PlacingOrder order = new PlacingOrder(orderNo, in.customerOrderId(), in.customerOrderNo(), in.customerId(),
        in.currencyId(), in.orderDate(), in.requestedDate(), in.placeOfSupply(), in.locationId(), in.salesStaffId(),
        in.discountPercent(), in.discountPercent() == null && orderDiscounts.amount().signum() > 0
            ? orderDiscounts.amount() : null,
        in.discountReasonCode(), exemption == null ? null : exemption.code(),
        exemption == null ? null : exemption.number(), exemption == null ? null : exemption.holder(),
        subtotal.amount(), lineDiscounts.amount(), orderDiscounts.amount(),
        byKind.getOrDefault(TaxKind.GST, zero).amount(), byKind.getOrDefault(TaxKind.HST, zero).amount(),
        byKind.getOrDefault(TaxKind.QST, zero).amount(), byKind.getOrDefault(TaxKind.PST, zero).amount(),
        taxTotal.amount(), subtotal.plus(taxTotal).amount());
    List<PlacingLine> lines = new ArrayList<>();
    for (int i = 0; i < in.lines().size(); i++) {
      OrderLineToPlace l = in.lines().get(i);
      lines.add(new PlacingLine(i + 1, l.productId(), l.description(), l.quantity(), l.unitOfMeasureId(),
          l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(), l.priceOverrideReasonCode(),
          l.discountPercent(), l.discountAmount(), l.discountReasonCode(), nz(l.orderDiscountAmount()),
          l.taxCategoryCode(), l.lineAmount(), lineTax.getOrDefault(i, zero).amount(), l.salesStaffId()));
    }
    List<Long> ids = placeOrder.execute(uow, new PlaceOrderOperation.Input(companyId, order, lines,
        clock.instant(), rc.userId(), rc.requestId()));
    demand(uow, rc, ids.get(0));
    return new PlacedOrder(ids.get(0), orderNo, List.copyOf(ids.subList(1, ids.size())), subtotal.amount(),
        taxTotal.amount(), subtotal.plus(taxTotal).amount());
  }

  /**
   * Lines added to a customer order's open sales order (§33.15 step 9f2),
   * as its customer order priced them, after its last: taxed on {@code date}
   * at the order's place of supply (its exemption kept), its totals raised,
   * audited LINES_ADDED, reserved at once. 409 ORDER_NOT_OPEN,
   * PART_OF_A_CUSTOMER_ORDER (not a customer order's). Returns the lines'
   * ids in the order given.
   */
  List<Long> addLines(UnitOfWork uow, RequestContext rc, long orderId, List<OrderLineToPlace> in, LocalDate date) {
    long companyId = rc.companyId();
    if (in.isEmpty()) {
      throw new IllegalArgumentException("Lines added are some");
    }
    OrderForPosting order = lockOrder.execute(uow, new LockOrderForPostingOperation.Input(companyId, orderId))
        .orElse(null);
    if (order == null || !SalesOrderStatus.OPEN.name().equals(order.status())) {
      throw new ConflictException("ORDER_NOT_OPEN", "Sales order " + orderId + " is not open");
    }
    if (order.customerOrderId() == null) {
      throw new ConflictException("PART_OF_A_CUSTOMER_ORDER", "Only a customer order's sales orders take lines so");
    }
    if (order.placeOfSupply() == null) {
      throw new ConflictException("PLACE_OF_SUPPLY_REQUIRED", "the place of supply is needed to calculate the taxes");
    }
    Currency currency = currencies.currency(uow, companyId, order.currencyId())
        .orElseThrow(() -> new IllegalStateException("Unknown currency " + order.currencyId()));
    List<TaxLine> taxLines = new ArrayList<>();
    Money subtotal = Money.zero(currency);
    Money lineDiscounts = Money.zero(currency);
    Money orderDiscounts = Money.zero(currency);
    for (int i = 0; i < in.size(); i++) {
      OrderLineToPlace l = in.get(i);
      Money amount = Money.of(l.lineAmount(), currency);
      Money share = Money.of(nz(l.orderDiscountAmount()), currency);
      Money gross = Money.of(l.quantity().multiply(l.unitPrice()), currency).rounded();
      subtotal = subtotal.plus(amount);
      orderDiscounts = orderDiscounts.plus(share);
      lineDiscounts = lineDiscounts.plus(gross.minus(amount.plus(share)));
      if (l.taxCategoryCode() != null) {
        taxLines.add(new TaxLine(String.valueOf(i), amount, l.taxCategoryCode()));
      }
    }
    Set<TaxKind> exempt = order.taxExemptionCode() != null
        ? taxes.exemption(uow, companyId, order.taxExemptionCode()).map(TaxApi.Exemption::kinds).orElse(Set.of())
        : Set.of();
    Map<TaxKind, Money> byKind = new EnumMap<>(TaxKind.class);
    Map<Integer, Money> lineTax = new HashMap<>();
    Money taxTotal = Money.zero(currency);
    if (!taxLines.isEmpty()) {
      TaxResult result = taxes.calculate(uow, companyId,
          new TaxRequest(date, order.placeOfSupply(), currency, taxLines, exempt));
      taxTotal = result.taxTotal();
      for (RateTotal rate : result.rates()) {
        byKind.merge(rate.rate().kind(), rate.tax(), Money::plus);
      }
      result.lines().forEach(t -> lineTax.put(Integer.parseInt(t.key()), t.taxTotal()));
    }
    Money zero = Money.zero(currency);
    long last = order.lines().stream().mapToLong(OrderLine::lineNo).max().orElse(0);
    List<PlacingLine> lines = new ArrayList<>();
    for (int i = 0; i < in.size(); i++) {
      OrderLineToPlace l = in.get(i);
      lines.add(new PlacingLine(last + i + 1, l.productId(), l.description(), l.quantity(), l.unitOfMeasureId(),
          l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(), l.priceOverrideReasonCode(),
          l.discountPercent(), l.discountAmount(), l.discountReasonCode(), nz(l.orderDiscountAmount()),
          l.taxCategoryCode(), l.lineAmount(), lineTax.getOrDefault(i, zero).amount(), l.salesStaffId()));
    }
    List<Long> ids = addLines.execute(uow, new AddOrderLinesOperation.Input(companyId, orderId, lines,
        new SalesOrderRepository.AddedAmounts(subtotal.amount(), lineDiscounts.amount(), orderDiscounts.amount(),
            byKind.getOrDefault(TaxKind.GST, zero).amount(), byKind.getOrDefault(TaxKind.HST, zero).amount(),
            byKind.getOrDefault(TaxKind.QST, zero).amount(), byKind.getOrDefault(TaxKind.PST, zero).amount(),
            taxTotal.amount(), subtotal.plus(taxTotal).amount()), clock.instant(), rc.userId(), rc.requestId()));
    demand(uow, rc, orderId);
    return ids;
  }

  private static BigDecimal nz(BigDecimal v) {
    return v == null ? BigDecimal.ZERO : v;
  }

  // ---- posting (§33.15 step 9b2) ----

  /**
   * POST /sales/orders/{id}/post: an invoice of whole lines, posted at once
   * as a back-office invoice is (§28.5): taxed on its date, its number, the
   * stock leaving with each line's reservation, cost of goods sold, the GL
   * entry, commissions, the customer ledger, the credit check, and a
   * register entry of the order (SALES_ORDER). The lines keep the prices,
   * discounts and shares of the order's discount the order computed.
   *
   * <p>
   * Body, every field optional: {@code version} (the order's, as last
   * read), {@code lineIds} (the lines to post; left out: every line not
   * posted yet), {@code postingDate} (the invoice's date; left out: the work
   * date). A line posts whole or not at all (decided with the user
   * 2026-12-23).
   */
  public Posted post(RequestContext rc, long orderId, JsonNode body) {
    permissions.require(rc, POST_PERMISSION); // before the body is read (§16.4)
    Long version = body != null && body.hasNonNull("version") && body.get("version").canConvertToLong()
        ? body.get("version").asLong() : null;
    LocalDate date = postingDate(body, rc);
    List<Long> asked = lineIds(body);
    return uowFactory.execute(uow -> post(uow, rc, orderId, version, date, asked, false));
  }

  /**
   * SalesApi.postOrderLines (§33.15 step 9e): lines of a customer order's
   * sales order picked up at the till, posted as the back office posts them,
   * in the caller's transaction, but with no register entry or credit check
   * (the POS completion writes and checks its own) and no
   * CustomerOrderLinesPosted (the POS does that work itself).
   */
  Posted pickUp(UnitOfWork uow, RequestContext rc, long orderId, List<Long> lineIds, LocalDate date) {
    return post(uow, rc, orderId, null, date, List.copyOf(lineIds), true);
  }

  /**
   * SalesApi.quoteOrderLines: what posting these lines now would invoice
   * (§33.15 step 9e), taxed as posting taxes them: their amounts as the order
   * computed them, the taxes on {@code date} at the order's place of supply,
   * less the kinds its tax exemption takes off. Empty for no open order of
   * the company; 409 LINE_ALREADY_POSTED, NOT_A_LINE_OF_THE_ORDER.
   */
  Optional<SalesApi.OrderLinesQuote> quote(UnitOfWork uow, long companyId, long orderId, List<Long> lineIds,
      LocalDate date) {
    OrderForPosting order = lockOrder.execute(uow, new LockOrderForPostingOperation.Input(companyId, orderId))
        .orElse(null);
    if (order == null || !SalesOrderStatus.OPEN.name().equals(order.status())) {
      return Optional.empty();
    }
    Currency currency = currencies.currency(uow, companyId, order.currencyId())
        .orElseThrow(() -> new IllegalStateException("Sales order " + orderId + " has no live currency"));
    Map<Long, OrderLine> byId = new HashMap<>();
    order.lines().forEach(l -> byId.put(l.id(), l));
    List<TaxLine> taxLines = new ArrayList<>();
    Money subtotal = Money.zero(currency);
    for (int k = 0; k < lineIds.size(); k++) {
      OrderLine l = byId.get(lineIds.get(k));
      if (l == null) {
        throw (ConflictException) new ConflictException("NOT_A_LINE_OF_THE_ORDER", "Line " + lineIds.get(k)
            + " is not a line of sales order " + order.orderNo()).param("orderNo", order.orderNo());
      }
      if (l.postedInvoiceId() != null) {
        throw (ConflictException) new ConflictException("LINE_ALREADY_POSTED", "Line " + l.lineNo()
            + " of sales order " + order.orderNo() + " is already posted").param("lineNo", l.lineNo());
      }
      if (l.cancelled()) {
        throw (ConflictException) new ConflictException("LINE_CANCELLED", "Line " + l.lineNo()
            + " of sales order " + order.orderNo() + " is cancelled").param("lineNo", l.lineNo());
      }
      Money amount = Money.of(l.lineAmount(), currency);
      subtotal = subtotal.plus(amount);
      if (l.taxCategoryCode() != null) {
        taxLines.add(new TaxLine(String.valueOf(k), amount, l.taxCategoryCode()));
      }
    }
    Set<TaxKind> exempt = order.taxExemptionCode() == null ? Set.of()
        : taxes.exemption(uow, companyId, order.taxExemptionCode()).map(TaxApi.Exemption::kinds).orElse(Set.of());
    Map<TaxKind, Money> byKind = new EnumMap<>(TaxKind.class);
    Money taxTotal = Money.zero(currency);
    if (!taxLines.isEmpty()) {
      if (order.placeOfSupply() == null) {
        throw new ConflictException("PLACE_OF_SUPPLY_REQUIRED", "the place of supply is needed to calculate the taxes");
      }
      TaxResult result = taxes.calculate(uow, companyId, new TaxRequest(date, order.placeOfSupply(), currency,
          taxLines, exempt));
      taxTotal = result.taxTotal();
      for (RateTotal rate : result.rates()) {
        byKind.merge(rate.rate().kind(), rate.tax(), Money::plus);
      }
    }
    Money zero = Money.zero(currency);
    return Optional.of(new SalesApi.OrderLinesQuote(subtotal.amount(),
        byKind.getOrDefault(TaxKind.GST, zero).amount(), byKind.getOrDefault(TaxKind.HST, zero).amount(),
        byKind.getOrDefault(TaxKind.QST, zero).amount(), byKind.getOrDefault(TaxKind.PST, zero).amount(),
        taxTotal.amount(), subtotal.plus(taxTotal).amount()));
  }

  private Posted post(UnitOfWork uow, RequestContext rc, long orderId, Long version, LocalDate date,
      List<Long> asked, boolean pickup) {
    long companyId = rc.companyId();
    OrderForPosting order = lockOrder.execute(uow, new LockOrderForPostingOperation.Input(companyId, orderId))
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "salesOrder not found"));
    if (!SalesOrderStatus.OPEN.name().equals(order.status())) {
      throw new ConflictException("ORDER_NOT_OPEN", "Only an open order posts");
    }
    if (version != null && version != order.version()) {
      throw new ConflictException("VERSION_CONFLICT", "salesOrder was changed by someone else; reload and retry");
    }
    // the lines asked, in the order's line order: whole lines not posted yet
    Map<Long, Integer> indexOf = new HashMap<>();
    for (int i = 0; i < order.lines().size(); i++) {
      indexOf.put(order.lines().get(i).id(), i);
    }
    Validation v = Validation.check();
    Set<Long> chosen = new LinkedHashSet<>();
    if (asked == null) {
      order.lines().stream().filter(OrderLine::open).forEach(l -> chosen.add(l.id()));
    } else {
      for (int k = 0; k < asked.size(); k++) {
        Integer i = indexOf.get(asked.get(k));
        if (i == null || !chosen.add(asked.get(k))) {
          v.add("lineIds[" + k + "]", "NOT_A_LINE_OF_THE_ORDER", "is not a line of this order (or is given twice)");
        } else if (order.lines().get(i).postedInvoiceId() != null) {
          v.add("lineIds[" + k + "]", "LINE_ALREADY_POSTED", "line " + order.lines().get(i).lineNo()
              + " is already posted", Validation.params("lineNo", order.lines().get(i).lineNo()));
        } else if (order.lines().get(i).cancelled()) {
          v.add("lineIds[" + k + "]", "LINE_CANCELLED", "line " + order.lines().get(i).lineNo()
              + " is cancelled", Validation.params("lineNo", order.lines().get(i).lineNo()));
        }
      }
    }
    v.throwIfInvalid();
    if (chosen.isEmpty()) {
      throw new ConflictException("NOTHING_TO_POST", "Every line of the order is posted");
    }
    List<OrderLine> lines = order.lines().stream().filter(l -> chosen.contains(l.id())).toList();

    Currency currency = currencies.currency(uow, companyId, order.currencyId())
        .orElseThrow(() -> new IllegalStateException("Sales order " + orderId + " has no live currency"));
    List<SalesRepository.SaleDraftLine> draftLines = new ArrayList<>();
    Map<Long, Long> byLineNo = new LinkedHashMap<>();
    Money subtotal = Money.zero(currency);
    Money taxTotal = Money.zero(currency);
    Money lineDiscounts = Money.zero(currency);
    Money orderDiscount = Money.zero(currency);
    for (int k = 0; k < lines.size(); k++) {
      OrderLine l = lines.get(k);
      long lineNo = k + 1;
      byLineNo.put(lineNo, l.id());
      draftLines.add(new SalesRepository.SaleDraftLine(lineNo, l.productId(), l.description(), l.quantity(),
          l.unitOfMeasureId(), l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(),
          l.priceOverrideReasonCode(), l.discountPercent(), l.discountAmount(), l.discountReasonCode(),
          l.orderDiscountAmount(), l.taxCategoryCode(), l.lineAmount(), l.taxAmount(), l.salesStaffId(), null,
          null));
      Money amount = Money.of(l.lineAmount(), currency);
      Money share = Money.of(l.orderDiscountAmount(), currency);
      Money gross = Money.of(l.unitPrice(), currency).times(l.quantity()).rounded();
      subtotal = subtotal.plus(amount);
      taxTotal = taxTotal.plus(Money.of(l.taxAmount(), currency));
      orderDiscount = orderDiscount.plus(share);
      lineDiscounts = lineDiscounts.plus(gross.minus(amount).minus(share));
    }
    // the order's discount as these lines carry it: its percentage, or its amount's shares
    BigDecimal discountAmount = order.discountPercent() == null && orderDiscount.amount().signum() != 0
        ? orderDiscount.amount() : null;
    Instant now = clock.instant();
    SalesRepository.SaleDraft draft = new SalesRepository.SaleDraft(companyId, order.customerId(),
        order.currencyId(), date, order.placeOfSupply(), order.locationId(), order.customerReference(),
        order.salesStaffId(), order.discountPercent(), discountAmount, order.discountReasonCode(),
        lineDiscounts.amount(), orderDiscount.amount(), subtotal.amount(), taxTotal.amount(),
        subtotal.plus(taxTotal).amount(), dueDate(uow, companyId, order.customerId(), date),
        order.taxExemptionCode(), order.taxExemptionNumber(), order.taxExemptionHolder(), now, rc.userId());
    SalesPostingService.Outcome outcome;
    try {
      outcome = posting.postOrder(uow, rc, draft, draftLines, new SalesPostingService.OrderLines(orderId,
          order.orderNo(), byLineNo, order.customerOrderId(), order.customerOrderNo()), pickup);
    } catch (ValidationFailedException e) {
      throw onOrderLines(e, lines, indexOf);
    }

    // each order line names the invoice line it went out on (the invoice's lines, in the same order)
    Map<Long, Long> invoiceLines = new LinkedHashMap<>();
    for (int k = 0; k < lines.size(); k++) {
      invoiceLines.put(lines.get(k).id(), outcome.lineIds().get(k));
    }
    markPosted.execute(uow, new MarkOrderLinesPostedOperation.Input(companyId, orderId, outcome.invoiceId(),
        outcome.invoiceNo(), invoiceLines, now, rc.userId(), rc.requestId()));
    // the last lines: the order is done (§35.9)
    boolean done = order.lines().stream().allMatch(l -> !l.open() || chosen.contains(l.id()));
    if (done) { // lines cancelled with its customer order never went out: closed, not posted
      boolean cancelled = order.lines().stream().anyMatch(OrderLine::cancelled);
      complete.execute(uow, new CompleteOrderOperation.Input(companyId, orderId,
          cancelled ? SalesOrderStatus.CLOSED : SalesOrderStatus.POSTED, null, now, rc.userId(), rc.requestId()));
    }
    // the posted lines' reservations went with their stock; what is left still wants its own (nothing once done)
    demand(uow, rc, orderId);
    List<Long> postedLines = List.copyOf(invoiceLines.keySet());
    if (!pickup && order.customerOrderId() != null) { // a delivery: the POS applies the rest (§33.15 step 9e)
      eventBus.publish(uow, new CustomerOrderLinesPosted(companyId, rc.userId(), rc.requestId(),
          order.customerOrderId(), orderId, order.orderNo(), postedLines, outcome.invoiceId(), outcome.invoiceNo(),
          date, outcome.receivablesAccountId(), outcome.depositApplied(), done));
    }
    return new Posted(outcome.invoiceId(), outcome.invoiceNo(), outcome.total(), postedLines, done,
        outcome.depositApplied(), SalesPostingService.sale(outcome));
  }

  /**
   * SalesApi.cancelOrderLines (§33.15 step 9f1): lines of an order of a
   * customer order cancelled with it, what they reserved released; the
   * order closed (CLOSED, the reason its close reason) once no line is left
   * to post. 409 NOT_FOUND (no open order), PART_OF_A_CUSTOMER_ORDER (not a
   * customer order's), NOT_A_LINE_OF_THE_ORDER, LINE_ALREADY_POSTED,
   * LINE_CANCELLED. Returns whether the order is done.
   */
  boolean cancelLines(UnitOfWork uow, RequestContext rc, long orderId, List<Long> lineIds, String reason) {
    long companyId = rc.companyId();
    OrderForPosting order = lockOrder.execute(uow, new LockOrderForPostingOperation.Input(companyId, orderId))
        .orElse(null);
    if (order == null || !SalesOrderStatus.OPEN.name().equals(order.status())) {
      throw new ConflictException("ORDER_NOT_OPEN", "Sales order " + orderId + " is not open");
    }
    if (order.customerOrderId() == null) {
      throw new ConflictException("PART_OF_A_CUSTOMER_ORDER", "Only a customer order's lines are cancelled");
    }
    Map<Long, OrderLine> byId = new HashMap<>();
    order.lines().forEach(l -> byId.put(l.id(), l));
    Set<Long> chosen = new LinkedHashSet<>();
    for (long lineId : lineIds) {
      OrderLine l = byId.get(lineId);
      if (l == null || !chosen.add(lineId)) {
        throw (ConflictException) new ConflictException("NOT_A_LINE_OF_THE_ORDER", "Line " + lineId
            + " is not a line of sales order " + order.orderNo()).param("orderNo", order.orderNo());
      }
      if (l.postedInvoiceId() != null) {
        throw (ConflictException) new ConflictException("LINE_ALREADY_POSTED", "Line " + l.lineNo()
            + " of sales order " + order.orderNo() + " is already posted").param("lineNo", l.lineNo());
      }
      if (l.cancelled()) {
        throw (ConflictException) new ConflictException("LINE_CANCELLED", "Line " + l.lineNo()
            + " of sales order " + order.orderNo() + " is cancelled").param("lineNo", l.lineNo());
      }
    }
    Instant now = clock.instant();
    String closeReason = reason == null ? null
        : reason.length() > MAX_REASON ? reason.substring(0, MAX_REASON) : reason;
    cancelLines.execute(uow, new CancelOrderLinesOperation.Input(companyId, orderId, List.copyOf(chosen),
        closeReason, now, rc.userId(), rc.requestId()));
    boolean done = order.lines().stream().allMatch(l -> !l.open() || chosen.contains(l.id()));
    if (done) {
      complete.execute(uow, new CompleteOrderOperation.Input(companyId, orderId, SalesOrderStatus.CLOSED,
          closeReason, now, rc.userId(), rc.requestId()));
    }
    demand(uow, rc, orderId); // what is left still wants its own; nothing once done
    return done;
  }

  // ---- closing (§33.15 step 9b3) ----

  /**
   * POST /sales/orders/{id}/close: the order is done with lines left (CLOSED,
   * moved to the posted orders, §35.9), what they reserved released. An
   * order with no line posted may be closed too, to keep it rather than
   * delete it. Body, optional: {@code version}, {@code reason} (at most 255
   * characters).
   */
  public void close(RequestContext rc, long orderId, JsonNode body) {
    permissions.require(rc, CLOSE_PERMISSION); // before the body is read (§16.4)
    Long version = body != null && body.hasNonNull("version") && body.get("version").canConvertToLong()
        ? body.get("version").asLong() : null;
    String reason = body != null && body.hasNonNull("reason") ? body.get("reason").asText().strip() : null;
    if (reason != null && reason.isEmpty()) {
      reason = null;
    }
    if (reason != null && reason.length() > MAX_REASON) {
      throw ValidationFailedException.field("reason", "TOO_LONG", "at most " + MAX_REASON + " characters",
          Validation.params("max", MAX_REASON));
    }
    String closeReason = reason;
    uowFactory.execute(uow -> {
      long companyId = rc.companyId();
      OrderForPosting order = lockOrder.execute(uow, new LockOrderForPostingOperation.Input(companyId, orderId))
          .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "salesOrder not found"));
      if (!SalesOrderStatus.OPEN.name().equals(order.status())) {
        throw new ConflictException("ORDER_NOT_OPEN", "Only an open order closes");
      }
      if (order.customerOrderId() != null) {
        throw new ConflictException("PART_OF_A_CUSTOMER_ORDER",
            "The order is part of a customer order: it closes with it");
      }
      if (version != null && version != order.version()) {
        throw new ConflictException("VERSION_CONFLICT", "salesOrder was changed by someone else; reload and retry");
      }
      complete.execute(uow, new CompleteOrderOperation.Input(companyId, orderId, SalesOrderStatus.CLOSED,
          closeReason, clock.instant(), rc.userId(), rc.requestId()));
      inventory.release(uow, rc, DOCUMENT_TYPE, orderId);
      return null;
    });
  }

  /** The invoice's due date: its date plus the customer's payment days, else the sales setup's, else 30. */
  private LocalDate dueDate(UnitOfWork uow, long companyId, long customerId, LocalDate date) {
    Long days = customers.customer(uow, companyId, customerId).map(CustomerInfo::paymentDays).orElse(null);
    if (days == null) {
      days = findDefaultPaymentDays.execute(uow, companyId).orElse((long) SalesSetup.DEFAULT_DAYS);
    }
    return date.plusDays(days);
  }

  /** The invoice's line paths (lines[k]) as the order's (lines[i]), so the client points at its own lines. */
  private static ValidationFailedException onOrderLines(ValidationFailedException e, List<OrderLine> lines,
      Map<Long, Integer> indexOf) {
    List<FieldError> errors = new ArrayList<>();
    String prefix = SalesInvoiceService.LINES + "[";
    for (FieldError fe : e.fieldErrors()) {
      String field = fe.field();
      if (field.startsWith(prefix)) {
        int close = field.indexOf(']');
        int k = Integer.parseInt(field.substring(prefix.length(), close));
        field = prefix + indexOf.get(lines.get(k).id()) + field.substring(close);
      }
      errors.add(new FieldError(field, fe.code(), fe.message(), fe.params()));
    }
    return new ValidationFailedException(e.getMessage(), errors);
  }

  private static LocalDate postingDate(JsonNode body, RequestContext rc) {
    if (body == null || !body.hasNonNull("postingDate")) {
      return rc.workDate();
    }
    try {
      return LocalDate.parse(body.get("postingDate").asText());
    } catch (DateTimeParseException e) {
      throw ValidationFailedException.field("postingDate", "INVALID_VALUE", "must be a date (YYYY-MM-DD)");
    }
  }

  /** The line ids asked; null: every line not posted yet. */
  private static List<Long> lineIds(JsonNode body) {
    if (body == null || !body.hasNonNull("lineIds")) {
      return null;
    }
    JsonNode ids = body.get("lineIds");
    if (!ids.isArray()) {
      throw ValidationFailedException.field("lineIds", "INVALID_TYPE", "must be an array of line ids");
    }
    List<Long> out = new ArrayList<>();
    for (int k = 0; k < ids.size(); k++) {
      if (!ids.get(k).canConvertToLong()) {
        throw ValidationFailedException.field("lineIds[" + k + "]", "INVALID_VALUE", "must be a line id");
      }
      out.add(ids.get(k).asLong());
    }
    return out;
  }
}
