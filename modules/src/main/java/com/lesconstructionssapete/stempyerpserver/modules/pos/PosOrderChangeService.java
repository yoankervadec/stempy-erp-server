package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.StoredCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.ChangeAmounts;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.LineToCopy;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.OrderLineToFulfil;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.OrderToPay;
import com.lesconstructionssapete.stempyerpserver.modules.pos.TillService.Till;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindOrderToPayOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.HoldChangeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadLinesToCopyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadPosOptionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Reason;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Changes of customer orders at the till (docs/ARCHITECTURE.md §33.8,
 * §33.15 step 9f1): the register's open cart made a change of an order,
 * cancelling some of its open lines (or all of them: the order) for a
 * reason, and giving back what the order's deposits hold beyond what its
 * open lines still need, refunded in tenders or transferred to another open
 * order of the customer. Completing it is PosCheckoutService's; cancelling
 * is final.
 *
 * <p>
 * Like a pickup, a change is a cart of its own, of an order taken at this
 * store; its lines are whole lines, neither fulfilled nor cancelled nor held
 * by another open or suspended cart. Its total is the refund, below zero
 * (zero when the deposits are transferred, or nothing is given back).
 */
public class PosOrderChangeService {

  /** Cancel lines of a customer order, or the order, and give back its deposits; else an approval. */
  public static final String CANCEL = "pos.customerOrder.cancel";

  /**
   * What a change does to its order: the lines it cancels, what they come
   * to, and what the order's deposits give back (excess: what they hold
   * beyond the open lines left).
   */
  record Plan(List<OrderLineToFulfil> lines, BigDecimal cancelled, BigDecimal excess, BigDecimal openLeft) {
  }

  private final UnitOfWorkFactory uowFactory;
  private final TillService tills;
  private final PosCartService carts;
  private final PricingApi pricing;
  private final FindOrderToPayOperation findOrder;
  private final LoadOrderLinesOperation loadLines;
  private final HoldChangeOperation hold;
  private final LoadPosOptionsOperation loadOptions;
  private final LoadLinesToCopyOperation loadCopies;
  private final Clock clock;

  public PosOrderChangeService(UnitOfWorkFactory uowFactory, TillService tills, PosCartService carts,
      PricingApi pricing, FindOrderToPayOperation findOrder, LoadOrderLinesOperation loadLines,
      HoldChangeOperation hold, LoadPosOptionsOperation loadOptions, LoadLinesToCopyOperation loadCopies,
      Clock clock) {
    this.loadOptions = loadOptions;
    this.loadCopies = loadCopies;
    this.uowFactory = uowFactory;
    this.tills = tills;
    this.carts = carts;
    this.pricing = pricing;
    this.findOrder = findOrder;
    this.loadLines = loadLines;
    this.hold = hold;
    this.clock = clock;
  }

  /**
   * POST /pos/carts/{id}/order-change {version, orderId, lineIds,
   * cancelOrder, reasonCode, replaceLineIds, transferOrderId}: the register's
   * open cart, without payments, made a change of the order (§33.15 steps
   * 9f1, 9f2): the lines asked cancelled (cancelOrder: every open line), for
   * reasonCode; the lines of replaceLineIds cancelled and added again as the
   * cart's lines (replacesOrderLineId: their price or source may change);
   * the cart's own lines added to the order. Its total: the order's open
   * lines left, plus the cart's lines, less the deposits held: above zero,
   * what is paid now is a deposit; below zero, refunded, or transferred to
   * transferOrderId. orderId null: a change no more, its lines back to the
   * order (its replacing lines dropped). The cart takes the order's
   * customer. 409 as PATCH, CART_HAS_PAYMENTS, CHANGE_ALONE (a cart with
   * lines of its own made or unmade a change, a quote, an order, a pickup, a
   * payment on account or a deposit), CUSTOMER_ORDER_NOT_OPEN,
   * ORDER_OF_ANOTHER_STORE, ORDER_OTHER_CUSTOMER, LINE_IN_ANOTHER_CART (with
   * cancelOrder); 422 orderId NOT_FOUND, lineIds[i] and replaceLineIds[i]
   * NOT_A_LINE_OF_THE_ORDER (or given twice), LINE_FULFILLED,
   * LINE_CANCELLED, LINE_IN_ANOTHER_CART, replaceLineIds NOT_APPLICABLE
   * (with cancelOrder), reasonCode REQUIRED, UNKNOWN_REASON_CODE (lines
   * cancelled), transferOrderId NOT_FOUND, SAME_ORDER,
   * CUSTOMER_ORDER_NOT_OPEN, ORDER_OTHER_CUSTOMER. What is to change and
   * what is transferred are checked at completion.
   */
  public Map<String, Object> change(RequestContext rc, String deviceKey, long id, JsonNode body) {
    Long version = body != null && body.hasNonNull("version") && body.get("version").canConvertToLong()
        ? body.get("version").asLong() : null;
    Long orderId = PosPickupService.longField(body, "orderId");
    List<Long> lineIds = PosPickupService.lineIds(body);
    List<Long> replaceIds = PosPickupService.lineIds(body, "replaceLineIds");
    boolean cancelOrder = body != null && body.hasNonNull("cancelOrder") && body.get("cancelOrder").asBoolean();
    String reasonCode = body != null && body.hasNonNull("reasonCode") ? body.get("reasonCode").asText().strip()
        : null;
    Long transferOrderId = PosPickupService.longField(body, "transferOrderId");
    List<FieldError> warnings = uowFactory.execute(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      StoredCart cart = carts.editable(uow, rc, till, id);
      PosCartService.checkVersion(cart, version);
      if (cart.isQuote() || cart.isOrder() || cart.isAccountPayment() || cart.isOrderPayment() || cart.isPickup()
          || (cart.isChange() ? !Objects.equals(cart.changeOrderId(), orderId) && carts.ownLines(uow, rc, id) > 0
              : cart.lines() > 0)) {
        throw new ConflictException("CHANGE_ALONE", "A change of an order is a cart of its own: start another "
            + "cart, or remove the cart's lines first");
      }
      if (orderId == null) {
        carts.syncReplacements(uow, rc, id, List.of());
        hold.execute(uow, new HoldChangeOperation.Input(rc.companyId(), id, null, List.of(), List.of(),
            new ChangeAmounts(null, cart.customerId(), null, null, null, null, null, null, null), clock.instant(),
            rc.userId(), rc.requestId()));
        return List.<FieldError>of();
      }
      if (cancelOrder && replaceIds != null && !replaceIds.isEmpty()) {
        throw ValidationFailedException.field("replaceLineIds", "NOT_APPLICABLE", "an order cancelled whole "
            + "keeps no line");
      }
      OrderToPay order = findOrder.execute(uow, new FindOrderToPayOperation.Input(rc.companyId(), orderId, true))
          .orElseThrow(() -> ValidationFailedException.field("orderId", "NOT_FOUND", "no customer order "
              + orderId));
      checkOrder(order, cart, till, loadOptions.execute(uow, new LoadPosOptionsOperation.Input(rc.companyId()))
          .orderChangesAnyStore());
      if (cart.changeOrderId() != null && !cart.changeOrderId().equals(orderId)) {
        carts.syncReplacements(uow, rc, id, List.of()); // another order's lines go
      }
      List<OrderLineToFulfil> lines = loadLines.execute(uow, LoadOrderLinesOperation.Input.ofOrder(
          rc.companyId(), order.id()));
      List<OrderLineToFulfil> chosen = choose(id, lines, lineIds, cancelOrder, "lineIds", Set.of());
      Set<Long> chosenIds = new HashSet<>();
      chosen.forEach(l -> chosenIds.add(l.id()));
      List<OrderLineToFulfil> replaced = choose(id, lines, replaceIds, false, "replaceLineIds", chosenIds);
      if (!replaced.isEmpty() && !order.open()) {
        throw (ConflictException) new ConflictException("CUSTOMER_ORDER_NOT_OPEN", "Customer order "
            + order.orderNo() + " is " + order.status()).param("orderNo", order.orderNo());
      }
      if (!chosen.isEmpty()) {
        checkReason(uow, rc.companyId(), reasonCode);
      }
      List<OrderLineToFulfil> held = new ArrayList<>(chosen);
      held.addAll(replaced);
      held.sort(java.util.Comparator.comparingLong(OrderLineToFulfil::lineNo));
      Plan plan = plan(order, lines, held);
      OrderToPay target = transferOrderId == null ? null
          : transferTarget(uow, rc.companyId(), order, transferOrderId, null);
      hold.execute(uow, new HoldChangeOperation.Input(rc.companyId(), id, order.orderNo(),
          held.stream().map(OrderLineToFulfil::id).toList(), held.stream().map(OrderLineToFulfil::lineNo).toList(),
          new ChangeAmounts(order.id(), order.customerId(), chosen.isEmpty() ? null : reasonCode,
              plan.cancelled(), null, target == null ? null : target.id(), null, plan.openLeft(),
              DrawerViews.money(order.depositsHeld())),
          clock.instant(), rc.userId(), rc.requestId()));
      List<Long> replacedIds = replaced.stream().map(OrderLineToFulfil::id).toList();
      List<LineToCopy> copies = replacedIds.isEmpty() ? List.of()
          : replacedIds.stream().map(loadCopies.execute(uow, new LoadLinesToCopyOperation.Input(rc.companyId(),
              replacedIds))::get).toList();
      return carts.syncReplacements(uow, rc, id, copies, true);
    });
    return carts.answer(rc, id, warnings);
  }

  /**
   * 409: an order still open, or done but holding deposits to give back,
   * taken at this store unless the POS setup's orderChangesAnyStore, of the
   * cart's customer if it has one.
   */
  static void checkOrder(OrderToPay order, StoredCart cart, Till till, boolean anyStore) {
    if (!changeable(order)) {
      throw (ConflictException) new ConflictException("CUSTOMER_ORDER_NOT_OPEN", "Customer order "
          + order.orderNo() + " is " + order.status()).param("orderNo", order.orderNo());
    }
    if (!anyStore && order.storeId() != cart.storeId()) {
      throw (ConflictException) new ConflictException("ORDER_OF_ANOTHER_STORE", "Customer order "
          + order.orderNo() + " is changed at the store that took it").param("orderNo", order.orderNo())
          .param("storeId", order.storeId());
    }
    Long customer = cart.customerId();
    if (customer != null && customer != till.register().walkInCustomerId() && customer != order.customerId()) {
      throw (ConflictException) new ConflictException("ORDER_OTHER_CUSTOMER", "Customer order "
          + order.orderNo() + " is another customer's").param("orderNo", order.orderNo());
    }
  }

  /** Open, or done with deposits still held (an overpaid order: they go back). */
  static boolean changeable(OrderToPay order) {
    return order.open() || order.status() == CustomerOrderStatus.FULFILLED && order.depositsHeld().signum() > 0;
  }

  /**
   * The lines cancelled or replaced, in line order: every open line
   * (cancelOrder; 409 LINE_IN_ANOTHER_CART when one is held), those asked
   * (422 on field[i]; a line in {@code taken} is given twice), or none.
   */
  private static List<OrderLineToFulfil> choose(long cartId, List<OrderLineToFulfil> lines, List<Long> asked,
      boolean cancelOrder, String field, Set<Long> taken) {
    if (cancelOrder) {
      List<OrderLineToFulfil> open = lines.stream().filter(OrderLineToFulfil::open).toList();
      for (OrderLineToFulfil l : open) {
        if (l.heldElsewhere(cartId) != null) {
          throw (ConflictException) new ConflictException("LINE_IN_ANOTHER_CART", "Line " + l.lineNo()
              + " is in another cart: let it go first").param("lineNo", l.lineNo());
        }
      }
      return open;
    }
    if (asked == null) {
      return List.of();
    }
    Map<Long, OrderLineToFulfil> byId = new HashMap<>();
    lines.forEach(l -> byId.put(l.id(), l));
    Validation v = Validation.check();
    Set<Long> seen = new HashSet<>();
    for (int i = 0; i < asked.size(); i++) {
      String at = field + "[" + i + "]";
      OrderLineToFulfil l = byId.get(asked.get(i));
      if (l == null || taken.contains(l.id()) || !seen.add(l.id())) {
        v.add(at, "NOT_A_LINE_OF_THE_ORDER", "is not a line of this order (or is given twice)");
      } else if (l.fulfilled()) {
        v.add(at, "LINE_FULFILLED", "line " + l.lineNo() + " was invoiced (" + l.invoiceNo() + "): return it",
            Validation.params("lineNo", l.lineNo(), "invoiceNo", l.invoiceNo()));
      } else if (l.cancelled()) {
        v.add(at, "LINE_CANCELLED", "line " + l.lineNo() + " was cancelled", Validation.params("lineNo",
            l.lineNo()));
      } else if (l.heldElsewhere(cartId) != null) {
        v.add(at, "LINE_IN_ANOTHER_CART", "line " + l.lineNo() + " is in another cart",
            Validation.params("lineNo", l.lineNo()));
      }
    }
    v.throwIfInvalid();
    return lines.stream().filter(l -> seen.contains(l.id())).toList();
  }

  /** 422 reasonCode REQUIRED, UNKNOWN_REASON_CODE: an enabled ORDER_CANCEL reason code. */
  private void checkReason(UnitOfWork uow, long companyId, String reasonCode) {
    if (reasonCode == null || reasonCode.isEmpty()) {
      throw ValidationFailedException.field("reasonCode", "REQUIRED", "is required: why the lines are cancelled");
    }
    Reason reason = pricing.reasons(uow, companyId, Set.of(reasonCode)).get(reasonCode);
    if (reason == null || !reason.isEnabled() || reason.kind() != ReasonKind.ORDER_CANCEL) {
      throw ValidationFailedException.field("reasonCode", "UNKNOWN_REASON_CODE", "no enabled ORDER_CANCEL reason "
          + "code " + reasonCode, Validation.params("code", reasonCode, "kind", ReasonKind.ORDER_CANCEL.name()));
    }
  }

  /**
   * What cancelling {@code chosen} does to the order: what they come to, and
   * what its deposits then hold beyond its open lines left (their amounts
   * as taken, taxes in), zero when they hold no more.
   */
  static Plan plan(OrderToPay order, List<OrderLineToFulfil> lines, List<OrderLineToFulfil> chosen) {
    Set<Long> ids = new HashSet<>();
    BigDecimal cancelled = BigDecimal.ZERO;
    for (OrderLineToFulfil l : chosen) {
      ids.add(l.id());
      cancelled = cancelled.add(l.amount());
    }
    BigDecimal openLeft = BigDecimal.ZERO;
    for (OrderLineToFulfil l : lines) {
      if (l.open() && !ids.contains(l.id())) {
        openLeft = openLeft.add(l.amount());
      }
    }
    BigDecimal excess = order.depositsHeld().subtract(openLeft).max(BigDecimal.ZERO);
    return new Plan(List.copyOf(chosen), DrawerViews.money(cancelled), DrawerViews.money(excess),
        DrawerViews.money(openLeft));
  }

  /**
   * The order the deposits go to, locked (422 on transferOrderId): another
   * open order of the same customer, its balance at least what goes to it
   * (excess null: not checked yet, the route's case).
   */
  OrderToPay transferTarget(UnitOfWork uow, long companyId, OrderToPay order, long targetId, BigDecimal excess) {
    String field = "transferOrderId";
    if (excess != null && excess.signum() == 0) {
      throw ValidationFailedException.field(field, "NOTHING_TO_TRANSFER", "the deposits of customer order "
          + order.orderNo() + " hold nothing beyond its open lines");
    }
    if (targetId == order.id()) {
      throw ValidationFailedException.field(field, "SAME_ORDER", "the deposits go to another order");
    }
    OrderToPay target = findOrder.execute(uow, new FindOrderToPayOperation.Input(companyId, targetId, true))
        .orElseThrow(() -> ValidationFailedException.field(field, "NOT_FOUND", "no customer order " + targetId));
    if (!target.open()) {
      throw ValidationFailedException.field(field, "CUSTOMER_ORDER_NOT_OPEN", "customer order "
          + target.orderNo() + " is " + target.status(), Validation.params("orderNo", target.orderNo()));
    }
    if (target.customerId() != order.customerId()) {
      throw ValidationFailedException.field(field, "ORDER_OTHER_CUSTOMER", "customer order " + target.orderNo()
          + " is another customer's", Validation.params("orderNo", target.orderNo()));
    }
    if (excess != null && excess.compareTo(target.balance()) > 0) {
      throw ValidationFailedException.field(field, "DEPOSIT_EXCEEDS_BALANCE", "only "
          + DrawerViews.money(target.balance()).toPlainString() + " is left to pay on customer order "
          + target.orderNo(), Validation.params("balance", DrawerViews.money(target.balance()), "orderNo",
          target.orderNo()));
    }
    return target;
  }

  /** The lines' sales order lines, by sales order. */
  static Map<Long, List<Long>> bySalesOrder(List<OrderLineToFulfil> lines) {
    Map<Long, List<Long>> out = new java.util.LinkedHashMap<>();
    lines.forEach(l -> out.computeIfAbsent(l.salesOrderId(), k -> new ArrayList<>()).add(l.salesOrderLineId()));
    return out;
  }
}
