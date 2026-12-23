package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.LineDemand;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.StoredCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.OrderLineToFulfil;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.OrderToPay;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.PickupAmounts;
import com.lesconstructionssapete.stempyerpserver.modules.pos.TillService.Till;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindOrderNoOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindOrderToPayOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.HoldPickupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderService;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Pickups of customer orders at the till (docs/ARCHITECTURE.md §33.8,
 * §33.15 step 9e): what an order has ready, and the register's open cart
 * made a pickup of some of it. Completing a pickup is PosCheckoutService's.
 *
 * <p>
 * A line is <b>ready</b> when its sales order line holds all it wants
 * (RESERVED, no backorder), or wants no stock (a service); the allocation
 * job decides that every minute, so it is read live, never stored. A pickup
 * takes whole lines (a sales order line posts whole), of one order taken
 * for pickup at this store, ready, not fulfilled and not held by another open
 * or suspended cart. Its amounts are what posting those lines would invoice
 * today (SalesApi.quoteOrderLines, one invoice per sales order), less what
 * the order's deposits still hold, up to that total.
 */
public class PosPickupService {

  /** One line of an order as a pickup sees it. */
  public record PickupLineView(long id, long lineNo, long productId, String description, BigDecimal quantity,
      String unitCode, BigDecimal unitPrice, BigDecimal lineAmount, BigDecimal taxAmount, long sourceLocationId,
      long salesOrderId, BigDecimal reserved, boolean ready, boolean fulfilled, String invoiceNo,
      LocalDate fulfilledOn, Long heldByCartId, boolean cancelled, LocalDate cancelledOn) {
  }

  /**
   * An order as a pickup sees it: GET /pos/carts/pickup.
   *
   * @param depositsHeld    what its deposits hold: neither applied nor given back
   * @param depositRefunded what left its deposits: refunded, or transferred (§33.15 step 9f1)
   * @param cancelledTotal  what its cancelled lines came to, taxes in
   * @param balance         what is left to pay on it (below zero: its deposits hold more than its open lines)
   */
  public record PickupView(long id, String orderNo, CustomerOrderStatus status, Fulfillment fulfillment,
      long storeId, PosCartService.CustomerRef customer, BigDecimal total, BigDecimal depositTotal,
      BigDecimal depositApplied, BigDecimal depositsHeld, BigDecimal balance, BigDecimal cancelledTotal,
      BigDecimal depositRefunded, List<PickupLineView> lines) {
  }

  private final UnitOfWorkFactory uowFactory;
  private final TillService tills;
  private final PosCartService carts;
  private final CustomersApi customers;
  private final InventoryApi inventory;
  private final SalesApi sales;
  private final FindOrderToPayOperation findOrder;
  private final FindOrderNoOperation findOrderNo;
  private final LoadOrderLinesOperation loadLines;
  private final HoldPickupOperation hold;
  private final Clock clock;

  public PosPickupService(UnitOfWorkFactory uowFactory, TillService tills, PosCartService carts,
      CustomersApi customers, InventoryApi inventory, SalesApi sales, FindOrderToPayOperation findOrder,
      FindOrderNoOperation findOrderNo, LoadOrderLinesOperation loadLines, HoldPickupOperation hold, Clock clock) {
    this.uowFactory = uowFactory;
    this.tills = tills;
    this.carts = carts;
    this.customers = customers;
    this.inventory = inventory;
    this.sales = sales;
    this.findOrder = findOrder;
    this.findOrderNo = findOrderNo;
    this.loadLines = loadLines;
    this.hold = hold;
    this.clock = clock;
  }

  /**
   * GET /pos/carts/pickup?orderNo= (or orderId=): the order, any store's, its
   * deposits and balance, and each line: ready, fulfilled (its invoice), or
   * held by a cart. 404 NOT_FOUND.
   */
  public PickupView order(RequestContext rc, String deviceKey, String orderNo, Long orderId) {
    return uowFactory.executeReadOnly(uow -> {
      tills.till(uow, rc, deviceKey, false);
      Long id = orderId != null ? orderId
          : orderNo == null || orderNo.isBlank() ? null
              : findOrderNo.execute(uow, new FindOrderNoOperation.Input(rc.companyId(), orderNo.strip()))
                  .orElse(null);
      OrderToPay order = id == null ? null
          : findOrder.execute(uow, new FindOrderToPayOperation.Input(rc.companyId(), id, false)).orElse(null);
      if (order == null) {
        throw new ResourceNotFoundException("NOT_FOUND", "posCustomerOrder not found");
      }
      List<OrderLineToFulfil> lines = loadLines.execute(uow, LoadOrderLinesOperation.Input.ofOrder(
          rc.companyId(), order.id()));
      Map<Long, LineDemand> demand = demand(uow, rc.companyId(), lines);
      List<PickupLineView> out = new ArrayList<>();
      for (OrderLineToFulfil l : lines) {
        LineDemand d = demand.get(l.salesOrderLineId());
        out.add(new PickupLineView(l.id(), l.lineNo(), l.productId(), l.description(), l.quantity(), l.unitCode(),
            l.unitPrice(), DrawerViews.money(l.lineAmount()), DrawerViews.money(l.taxAmount()), l.sourceLocationId(),
            l.salesOrderId(), d == null ? null : d.reserved(), l.open() && ready(l, demand), l.fulfilled(),
            l.invoiceNo(), l.fulfilledOn(), heldBy(l), l.cancelled(), l.cancelledOn()));
      }
      PosCartService.CustomerRef customer = customers.customer(uow, rc.companyId(), order.customerId())
          .map(c -> new PosCartService.CustomerRef(c.id(), c.customerNo(), c.name())).orElse(null);
      return new PickupView(order.id(), order.orderNo(), order.status(), order.fulfillment(), order.storeId(),
          customer, DrawerViews.money(order.total()), DrawerViews.money(order.depositTotal()),
          DrawerViews.money(order.depositApplied()), DrawerViews.money(order.depositsHeld()),
          DrawerViews.money(order.balance()), DrawerViews.money(order.cancelledTotal()),
          DrawerViews.money(order.depositRefunded()), out);
    });
  }

  /**
   * POST /pos/carts/{id}/pickup {version, orderId, lineIds}: the register's
   * open cart, without lines or payments, made a pickup of the order's lines
   * (all those ready when lineIds is left out); orderId null: a pickup no
   * more, its lines back to the order. The cart takes the order's customer.
   * 409 as PATCH, CART_HAS_PAYMENTS, PICKUP_ALONE (a cart with lines, a
   * quote, an order, a payment on account or a deposit),
   * CUSTOMER_ORDER_NOT_OPEN, NOT_A_PICKUP (a delivery), ORDER_OF_ANOTHER_STORE,
   * ORDER_OTHER_CUSTOMER (the cart has another customer), NOTHING_READY;
   * 422 orderId NOT_FOUND, lineIds[i] NOT_A_LINE_OF_THE_ORDER,
   * LINE_FULFILLED, LINE_IN_ANOTHER_CART, LINE_NOT_READY.
   */
  public Map<String, Object> pickup(RequestContext rc, String deviceKey, long id, JsonNode body) {
    Long version = body != null && body.hasNonNull("version") && body.get("version").canConvertToLong()
        ? body.get("version").asLong() : null;
    Long orderId = longField(body, "orderId");
    List<Long> lineIds = lineIds(body);
    uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      StoredCart cart = carts.editable(uow, rc, till, id);
      PosCartService.checkVersion(cart, version);
      if (cart.lines() > 0 || cart.isQuote() || cart.isOrder() || cart.isAccountPayment()
          || cart.isOrderPayment()) {
        throw new ConflictException("PICKUP_ALONE", "A pickup is a cart of its own: start another cart");
      }
      if (orderId == null) {
        hold.execute(uow, new HoldPickupOperation.Input(rc.companyId(), id, null, null, cart.customerId(),
            List.of(), List.of(), PickupAmounts.none(), clock.instant(), rc.userId(), rc.requestId()));
        return null;
      }
      OrderToPay order = findOrder.execute(uow, new FindOrderToPayOperation.Input(rc.companyId(), orderId, true))
          .orElseThrow(() -> ValidationFailedException.field("orderId", "NOT_FOUND", "no customer order "
              + orderId));
      checkOrder(order, cart, till);
      List<OrderLineToFulfil> lines = loadLines.execute(uow, LoadOrderLinesOperation.Input.ofOrder(
          rc.companyId(), order.id()));
      List<OrderLineToFulfil> chosen = choose(uow, rc.companyId(), id, lines, lineIds);
      LocalDate date = tills.openSession(uow, rc, till.register(), false).businessDate();
      PickupAmounts amounts = quote(uow, rc.companyId(), chosen, date, order.depositsHeld());
      hold.execute(uow, new HoldPickupOperation.Input(rc.companyId(), id, order.id(), order.orderNo(),
          order.customerId(), chosen.stream().map(OrderLineToFulfil::id).toList(),
          chosen.stream().map(OrderLineToFulfil::lineNo).toList(), amounts, clock.instant(), rc.userId(),
          rc.requestId()));
      return null;
    });
    return carts.answer(rc, id, List.of());
  }

  /** 409: an order open, taken for pickup at this store, of the cart's customer if it has one. */
  private static void checkOrder(OrderToPay order, StoredCart cart, Till till) {
    if (!order.open()) {
      throw (ConflictException) new ConflictException("CUSTOMER_ORDER_NOT_OPEN", "Customer order "
          + order.orderNo() + " is " + order.status()).param("orderNo", order.orderNo());
    }
    if (order.fulfillment() != Fulfillment.PICKUP) {
      throw (ConflictException) new ConflictException("NOT_A_PICKUP", "Customer order " + order.orderNo()
          + " is delivered: the back office posts it").param("orderNo", order.orderNo());
    }
    if (order.storeId() != cart.storeId()) {
      throw (ConflictException) new ConflictException("ORDER_OF_ANOTHER_STORE", "Customer order "
          + order.orderNo() + " is picked up at the store that took it").param("orderNo", order.orderNo())
          .param("storeId", order.storeId());
    }
    Long customer = cart.customerId();
    if (customer != null && customer != till.register().walkInCustomerId() && customer != order.customerId()) {
      throw (ConflictException) new ConflictException("ORDER_OTHER_CUSTOMER", "Customer order "
          + order.orderNo() + " is another customer's").param("orderNo", order.orderNo());
    }
  }

  /**
   * The lines the pickup takes, in line order: those asked, each checked
   * (422 on lineIds[i]); none asked: every line ready, not fulfilled, not
   * held by another cart (409 NOTHING_READY when there is none).
   */
  private List<OrderLineToFulfil> choose(UnitOfWork uow, long companyId, long cartId,
      List<OrderLineToFulfil> lines, List<Long> asked) {
    Map<Long, LineDemand> demand = demand(uow, companyId, lines);
    if (asked == null) {
      List<OrderLineToFulfil> ready = lines.stream().filter(l -> l.open() && l.heldElsewhere(cartId) == null
          && ready(l, demand)).toList();
      if (ready.isEmpty()) {
        throw new ConflictException("NOTHING_READY", "No line of the order is ready to pick up");
      }
      return ready;
    }
    Map<Long, OrderLineToFulfil> byId = new HashMap<>();
    lines.forEach(l -> byId.put(l.id(), l));
    Validation v = Validation.check();
    Set<Long> seen = new HashSet<>();
    for (int i = 0; i < asked.size(); i++) {
      String at = "lineIds[" + i + "]";
      OrderLineToFulfil l = byId.get(asked.get(i));
      if (l == null || !seen.add(l.id())) {
        v.add(at, "NOT_A_LINE_OF_THE_ORDER", "is not a line of this order (or is given twice)");
      } else if (l.fulfilled()) {
        v.add(at, "LINE_FULFILLED", "line " + l.lineNo() + " was invoiced (" + l.invoiceNo() + ")",
            Validation.params("lineNo", l.lineNo(), "invoiceNo", l.invoiceNo()));
      } else if (l.cancelled()) {
        v.add(at, "LINE_CANCELLED", "line " + l.lineNo() + " was cancelled", Validation.params("lineNo",
            l.lineNo()));
      } else if (l.heldElsewhere(cartId) != null) {
        v.add(at, "LINE_IN_ANOTHER_CART", "line " + l.lineNo() + " is in another cart",
            Validation.params("lineNo", l.lineNo()));
      } else if (!ready(l, demand)) {
        LineDemand d = demand.get(l.salesOrderLineId());
        v.add(at, "LINE_NOT_READY", "line " + l.lineNo() + "'s stock isn't all reserved yet",
            Validation.params("lineNo", l.lineNo(), "reserved", d == null ? BigDecimal.ZERO : d.reserved(),
                "quantity", d == null ? l.quantity() : d.quantity()));
      }
    }
    v.throwIfInvalid();
    if (seen.isEmpty()) {
      throw ValidationFailedException.field("lineIds", "REQUIRED", "at least one line, or none to take all ready");
    }
    return lines.stream().filter(l -> seen.contains(l.id())).toList();
  }

  /** The cart holding the line, or that took or cancelled it; null: none. */
  static Long heldBy(OrderLineToFulfil l) {
    if (l.holderOpen() || l.fulfilled()) {
      return l.pickupTransactionId();
    }
    if (l.changeHolderOpen() || l.cancelled()) {
      return l.changeTransactionId();
    }
    return null;
  }

  /** Ready: its sales order line holds all it wants, or wants no stock. */
  static boolean ready(OrderLineToFulfil l, Map<Long, LineDemand> demand) {
    LineDemand d = demand.get(l.salesOrderLineId());
    return d == null || d.fullyReserved();
  }

  /** Each sales order line's reservation, by its id, for the lines' sales orders; read without locks. */
  Map<Long, LineDemand> demand(UnitOfWork uow, long companyId, List<OrderLineToFulfil> lines) {
    Map<Long, LineDemand> out = new HashMap<>();
    Set<Long> orders = new HashSet<>();
    lines.stream().filter(OrderLineToFulfil::open).forEach(l -> orders.add(l.salesOrderId()));
    for (long orderId : orders) {
      inventory.demandLines(uow, companyId, SalesOrderService.DOCUMENT_TYPE, orderId)
          .forEach(d -> out.put(d.lineId(), d));
    }
    return out;
  }

  /**
   * What posting the lines today would invoice, one invoice per sales order
   * (SalesApi.quoteOrderLines), summed; the deposits held pay up to that.
   */
  PickupAmounts quote(UnitOfWork uow, long companyId, List<OrderLineToFulfil> lines, LocalDate date,
      BigDecimal depositsHeld) {
    Map<Long, List<Long>> bySalesOrder = bySalesOrder(lines);
    BigDecimal subtotal = BigDecimal.ZERO, gst = BigDecimal.ZERO, hst = BigDecimal.ZERO, qst = BigDecimal.ZERO,
        pst = BigDecimal.ZERO, tax = BigDecimal.ZERO, total = BigDecimal.ZERO;
    for (Map.Entry<Long, List<Long>> e : bySalesOrder.entrySet()) {
      SalesApi.OrderLinesQuote q = sales.quoteOrderLines(uow, companyId, e.getKey(), e.getValue(), date)
          .orElseThrow(() -> new ConflictException("CUSTOMER_ORDER_NOT_OPEN", "A sales order of the customer "
              + "order is no longer open"));
      subtotal = subtotal.add(q.subtotal());
      gst = gst.add(q.gstAmount());
      hst = hst.add(q.hstAmount());
      qst = qst.add(q.qstAmount());
      pst = pst.add(q.pstAmount());
      tax = tax.add(q.taxTotal());
      total = total.add(q.total());
    }
    BigDecimal applied = depositsHeld.max(BigDecimal.ZERO).min(total);
    return new PickupAmounts(subtotal, gst, hst, qst, pst, tax, total, applied);
  }

  /** The lines' sales order lines, by sales order, in the order the sales orders first come. */
  static Map<Long, List<Long>> bySalesOrder(List<OrderLineToFulfil> lines) {
    Map<Long, List<Long>> out = new LinkedHashMap<>();
    lines.forEach(l -> out.computeIfAbsent(l.salesOrderId(), k -> new ArrayList<>()).add(l.salesOrderLineId()));
    return out;
  }

  static Long longField(JsonNode body, String name) {
    if (body == null || !body.hasNonNull(name)) {
      return null;
    }
    if (!body.get(name).canConvertToLong()) {
      throw ValidationFailedException.field(name, "INVALID_VALUE", "must be an id");
    }
    return body.get(name).asLong();
  }

  /** The line ids asked; null: every ready line. */
  static List<Long> lineIds(JsonNode body) {
    return lineIds(body, "lineIds");
  }

  static List<Long> lineIds(JsonNode body, String field) {
    if (body == null || !body.hasNonNull(field)) {
      return null;
    }
    JsonNode ids = body.get(field);
    if (!ids.isArray()) {
      throw ValidationFailedException.field(field, "INVALID_TYPE", "must be an array of line ids");
    }
    List<Long> out = new ArrayList<>();
    for (int k = 0; k < ids.size(); k++) {
      if (!ids.get(k).canConvertToLong()) {
        throw ValidationFailedException.field(field + "[" + k + "]", "INVALID_VALUE", "must be a line id");
      }
      out.add(ids.get(k).asLong());
    }
    return out;
  }
}
