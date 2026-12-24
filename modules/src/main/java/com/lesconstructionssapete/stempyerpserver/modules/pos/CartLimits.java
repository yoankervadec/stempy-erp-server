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
 * for its discount (DOCUMENT_DISCOUNT, in percent of the sale lines' amounts
 * after their own discounts: what is brought back doesn't count). A discount
 * given as a percentage is compared as given, one given as an amount up to
 * its rounding (Discounts.Taken). As in the back office (§32.9 step 3), what was saved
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
   * unit, prices, discount and amounts, who approved it, whether its list
   * price is a past one (§33.10), and whether it replaces an order's line:
   * the cart's discount isn't spread over it (§33.15 step 9f2).
   */
  public record LineState(long id, long productId, long unitOfMeasureId, UnitConversion conversion,
      BigDecimal quantity, BigDecimal listPrice, BigDecimal unitPrice, BigDecimal discountPercent,
      BigDecimal lineAmount, BigDecimal orderDiscountAmount, Long approvedByEmployeeId, boolean pastPrice,
      boolean replacement) {
  }

  /** The cart as saved, in its currency (the base one). */
  public record CartState(String currencyCode, BigDecimal orderDiscountTotal, BigDecimal discountPercent,
      Long discountApprovedByEmployeeId, List<LineState> lines) {
  }

  /**
   * One thing asked: its kind, its value (a percentage; the net unit price
   * for BELOW_COST), its field, and the discount it is (null: not one).
   */
  record Ask(Limits.Kind kind, BigDecimal value, String path, Discounts.Taken discount) {

    Ask(Limits.Kind kind, BigDecimal value, String path) {
      this(kind, value, path, null);
    }

    static Ask of(Limits.Kind kind, Discounts.Taken discount, String path) {
      return new Ask(kind, discount.percent(), path, discount);
    }

    boolean coveredBy(Limits limits) {
      return limits.covers(kind, value) || discount != null && discount.within(limits.limit(kind));
    }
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
      return asks.stream().filter(a -> !a.coveredBy(limits)).toList();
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
      Discounts.Taken own = lineDiscount(after.currencyCode(), l);
      BigDecimal net = own.base().minus(own.off()).amount();
      boolean discounted = own.base().isPositive() && own.off().isPositive();
      if (discounted) {
        asks.add(Ask.of(Limits.Kind.LINE_DISCOUNT, own,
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
    Discounts.Taken discount = cartDiscount(after);
    if (discount.off().isPositive()) {
      cart.add(Ask.of(Limits.Kind.DOCUMENT_DISCOUNT, discount, after.discountPercent() != null
          ? PosTransaction.DISCOUNT_PERCENT.name() : PosTransaction.DISCOUNT_AMOUNT.name()));
    }
    boolean kept = before != null && discount.noMoreThan(cartDiscount(before));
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
    Discounts.Taken before = lineDiscount(currencyCode, was);
    return asks.stream().filter(a -> a.kind() == Limits.Kind.LINE_DISCOUNT)
        .allMatch(a -> a.discount().noMoreThan(before));
  }

  /** The line's own discount, off quantity x unit price: lineAmount + its share of the cart's is what is left. */
  private static Discounts.Taken lineDiscount(String currencyCode, LineState l) {
    Currency currency = Currency.getInstance(currencyCode);
    Money gross = Money.of(l.unitPrice(), currency).times(l.quantity()).rounded();
    Money net = Money.of(l.lineAmount().add(l.orderDiscountAmount()), currency);
    return new Discounts.Taken(gross.minus(net), gross, l.discountPercent());
  }

  /** The cart's discount, off the sale lines it is spread over (as CartCalculationService does). */
  private static Discounts.Taken cartDiscount(CartState c) {
    Currency currency = Currency.getInstance(c.currencyCode());
    Money base = Discounts.positiveTotal(Money.zero(currency), c.lines().stream().filter(l -> !l.replacement())
        .map(l -> Money.of(l.lineAmount().add(l.orderDiscountAmount()), currency)).toList());
    return new Discounts.Taken(Money.of(c.orderDiscountTotal(), currency), base, c.discountPercent());
  }

  /** How far below the list price the unit price is, in percent (negative: above it). */
  private static BigDecimal belowList(BigDecimal list, BigDecimal price) {
    if (list.signum() <= 0) {
      return price.compareTo(list) < 0 ? HUNDRED : BigDecimal.valueOf(-1);
    }
    return list.subtract(price).multiply(HUNDRED).divide(list, 4, RoundingMode.HALF_UP);
  }
}
