package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Limits;
import com.lesconstructionssapete.stempyerpserver.shared.Discounts;
import com.lesconstructionssapete.stempyerpserver.shared.Money;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

/**
 * What a saved cart asks beyond its list prices, against a POS role's limits
 * (docs/ARCHITECTURE.md §32.7, §33.15 step 4f). Pure: PosCartService loads
 * the cart before and after a save and acts on the answer.
 *
 * <p>
 * Each line asks for its discount (LINE_DISCOUNT, in percent of quantity x
 * unit price), a unit price other than the list price (PRICE_OVERRIDE, in
 * percent below it, negative above), and, when discounted or overridden, a
 * net unit price below the product's unit cost (BELOW_COST; a line at a past
 * price is checked too, at its list price: §33.10, step 5c); the cart asks
 * for its discount (DOCUMENT_DISCOUNT, in percent of the lines' amounts after
 * their own discounts). As in the back office (§32.9 step 3), what was saved
 * stays while it doesn't grow: a line of the same product at a unit price no
 * lower and a discount no larger in percent (so more units at the same
 * percentage keep it), the cart's discount no larger in percent. A kept
 * subject keeps its approver; anything else is checked again.
 */
public final class CartLimits {

  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  /** A unit cost's scale (inventory keeps 6). */
  private static final int COST_SCALE = 6;

  private CartLimits() {
  }

  /**
   * A line as saved: its id, product, unit and its conversion to the stock
   * unit, prices, discount and amounts, who approved it, and whether its
   * list price is a past one (§33.10).
   */
  public record LineState(long id, long productId, long unitOfMeasureId, UnitConversion conversion,
      BigDecimal quantity, BigDecimal listPrice, BigDecimal unitPrice, BigDecimal discountPercent,
      BigDecimal lineAmount, BigDecimal orderDiscountAmount, Long approvedByEmployeeId, boolean pastPrice) {
  }

  /** The cart as saved, in its currency (the base one). */
  public record CartState(String currencyCode, BigDecimal subtotal, BigDecimal orderDiscountTotal,
      BigDecimal discountPercent, Long discountApprovedByEmployeeId, List<LineState> lines) {
  }

  /** One thing asked: its kind, its value (a percentage; the net unit price for BELOW_COST) and its field. */
  record Ask(Limits.Kind kind, BigDecimal value, String path) {
  }

  /**
   * A line (its id) or the cart (lineId null), what it asks, whether that is
   * no more than when it was saved, and who approved it then.
   */
  record Subject(Long lineId, List<Ask> asks, boolean kept, Long approvedBefore) {

    boolean cart() {
      return lineId == null;
    }

    /** What these limits don't cover. */
    List<Ask> beyond(Limits limits) {
      return asks.stream().filter(a -> !limits.covers(a.kind(), a.value())).toList();
    }
  }

  /**
   * Each line of {@code after}, then the cart.
   *
   * @param before    the cart as it was stored before the save; null for a new cart
   * @param unitCosts the products' unit costs by id, per the stock unit (a product without one is never below
   *                  cost)
   */
  static List<Subject> subjects(CartState before, CartState after, Map<Long, BigDecimal> unitCosts) {
    Map<Long, LineState> stored = new LinkedHashMap<>();
    if (before != null) {
      before.lines().forEach(l -> stored.put(l.id(), l));
    }
    List<Subject> out = new ArrayList<>();
    for (int i = 0; i < after.lines().size(); i++) {
      LineState l = after.lines().get(i);
      String at = CartCalculationService.LINES + "[" + i + "].";
      List<Ask> asks = new ArrayList<>();
      BigDecimal gross = gross(after.currencyCode(), l);
      BigDecimal net = l.lineAmount().add(l.orderDiscountAmount());
      boolean discounted = gross.signum() > 0 && net.compareTo(gross) < 0;
      if (discounted) {
        asks.add(new Ask(Limits.Kind.LINE_DISCOUNT, Discounts.percent(gross.subtract(net), gross),
            at + (l.discountPercent() != null ? PosTransactionLine.DISCOUNT_PERCENT.name()
                : PosTransactionLine.DISCOUNT_AMOUNT.name())));
      }
      boolean overridden = l.listPrice() != null && l.unitPrice().compareTo(l.listPrice()) != 0;
      if (overridden) {
        asks.add(new Ask(Limits.Kind.PRICE_OVERRIDE, belowList(l.listPrice(), l.unitPrice()),
            at + PosTransactionLine.UNIT_PRICE.name()));
      }
      // the cost is per the stock unit: per the line's unit, as its price is (§33.17)
      BigDecimal cost = unitCosts.get(l.productId()) instanceof BigDecimal c
          ? l.conversion().costFromStock(c, COST_SCALE) : null;
      if ((discounted || overridden || l.pastPrice()) && cost != null && cost.signum() > 0 && l.quantity().signum() > 0) {
        BigDecimal netUnit = net.divide(l.quantity(), 4, RoundingMode.HALF_UP);
        if (netUnit.compareTo(cost) < 0) {
          asks.add(new Ask(Limits.Kind.BELOW_COST, netUnit, at + PosTransactionLine.UNIT_PRICE.name()));
        }
      }
      LineState was = stored.get(l.id());
      boolean kept = was != null && kept(before.currencyCode(), was, l, asks);
      out.add(new Subject(l.id(), asks, kept, was == null ? null : was.approvedByEmployeeId()));
    }
    List<Ask> cart = new ArrayList<>();
    BigDecimal percent = documentPercent(after);
    if (percent.signum() > 0) {
      cart.add(new Ask(Limits.Kind.DOCUMENT_DISCOUNT, percent, after.discountPercent() != null
          ? PosTransaction.DISCOUNT_PERCENT.name() : PosTransaction.DISCOUNT_AMOUNT.name()));
    }
    boolean kept = before != null && percent.compareTo(documentPercent(before)) <= 0;
    out.add(new Subject(null, cart, kept, before == null ? null : before.discountApprovedByEmployeeId()));
    return out;
  }

  /** The figures an APPROVAL_REQUIRED names: what, and (but below cost) the value and the limit. */
  static Map<String, Object> params(Ask ask, Limits limits) {
    Map<String, Object> params = new LinkedHashMap<>();
    params.put("what", ask.kind().name());
    if (ask.kind() != Limits.Kind.BELOW_COST) { // never tell the cashier the cost
      params.put("value", ask.value().setScale(2, RoundingMode.HALF_UP));
      BigDecimal limit = limits.limit(ask.kind());
      if (limit != null) {
        params.put("limit", limit.setScale(2, RoundingMode.HALF_UP));
      }
    }
    return params;
  }

  /** The same product in the same unit, at a unit price no lower, a discount no larger in percent. */
  private static boolean kept(String currencyCode, LineState was, LineState now, List<Ask> asks) {
    if (was.productId() != now.productId() || was.unitOfMeasureId() != now.unitOfMeasureId()
        || now.unitPrice().compareTo(was.unitPrice()) < 0) {
      return false;
    }
    // the line's own discount: lineAmount + its share of the cart's discount is the line after it
    BigDecimal gross = gross(currencyCode, was);
    BigDecimal before = Discounts.percent(gross.subtract(was.lineAmount().add(was.orderDiscountAmount())), gross);
    return asks.stream().filter(a -> a.kind() == Limits.Kind.LINE_DISCOUNT)
        .allMatch(a -> a.value().compareTo(before) <= 0);
  }

  /** quantity x unit price, rounded to the currency. */
  private static BigDecimal gross(String currencyCode, LineState l) {
    return Money.of(l.unitPrice(), Currency.getInstance(currencyCode)).times(l.quantity()).rounded().amount();
  }

  /** The cart's discount in percent of the lines before it (the subtotal is after it). */
  private static BigDecimal documentPercent(CartState c) {
    return Discounts.percent(c.orderDiscountTotal(), c.subtotal().add(c.orderDiscountTotal()));
  }

  /** How far below the list price the unit price is, in percent (negative: above it). */
  private static BigDecimal belowList(BigDecimal list, BigDecimal price) {
    if (list.signum() <= 0) {
      return price.compareTo(list) < 0 ? HUNDRED : BigDecimal.valueOf(-1);
    }
    return list.subtract(price).multiply(HUNDRED).divide(list, 4, RoundingMode.HALF_UP);
  }
}
