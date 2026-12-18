package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Currency;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.LocationInfo;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.OriginalLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.ReturnAsk;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.ReturnQuote;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * A cart's RETURN lines (docs/ARCHITECTURE.md §33.10, §33.15 step 5a), run by
 * CartCalculationService.
 *
 * <p>
 * calculate: a RETURN line brings back a SALE line of a completed
 * transaction (returnOfLineId), posted as an invoice line. It takes that
 * line's product, description, unit, tax category and sales staff, and its
 * price as SalesApi.quoteReturns gives it: what remains of the invoice line,
 * pro rata, the last units taking the rest, and its taxes as they were
 * charged (the invoice's snapshot, §19). Its amounts are negative; it takes
 * no discount, no override and no share of the cart's discount; its goods go
 * back to its location, the cart's when none is given.
 *
 * <p>
 * <p>
 * A RETURN line without returnOfLineId is a return without a receipt (§33.10,
 * step 5b): its product is the one brought back, priced by
 * CartCalculationService at the lowest price of the store's last
 * no_receipt_price_days and taxed at today's rates, negative.
 *
 * <p>
 * validate: returnOfLineId on a RETURN line only (NOT_APPLICABLE), naming a
 * SALE line of a completed transaction that was posted (NOT_RETURNABLE); no
 * more than remains of it (RETURN_EXCEEDS_SOLD, params remaining, lineNo); a
 * location newly named enabled and of the store's site (NOT_FOUND,
 * LOCATION_DISABLED, LOCATION_OF_ANOTHER_SITE), on a RETURN line only; no
 * discount, override or reason code on it (NOT_APPLICABLE). Sales and returns
 * share a cart (an exchange, step 5b): the cart's discount is the sale
 * lines', so a cart of returns only takes none (NOT_APPLICABLE).
 */
final class CartReturns {

  private static final String LINES = CartCalculationService.LINES;

  private final SalesApi sales;
  private final InventoryApi inventory;
  private final Originals loadOriginals;

  /** The lines of the company's transactions a return names, by id. */
  interface Originals {
    Map<Long, OriginalLine> load(UnitOfWork uow, long companyId, Collection<Long> lineIds);
  }

  CartReturns(SalesApi sales, InventoryApi inventory, Originals loadOriginals) {
    this.sales = sales;
    this.inventory = inventory;
    this.loadOriginals = loadOriginals;
  }

  /** The draft's RETURN lines, priced: by line index, what each brings back and its quote. */
  record Priced(Map<Integer, OriginalLine> originals, Map<Integer, ReturnQuote> quotes) {

    static final Priced NONE = new Priced(Map.of(), Map.of());

    boolean isEmpty() {
      return originals.isEmpty() && quotes.isEmpty();
    }
  }

  static boolean isReturn(Draft draft, int i) {
    Object kind = draft.get(LINES, i, PosTransactionLine.LINE_KIND.name());
    return kind == LineKind.RETURN || LineKind.RETURN.name().equals(kind);
  }

  /** A return without a receipt: a RETURN line naming no line sold (§33.10). */
  static boolean isNoReceipt(Draft draft, int i) {
    return isReturn(draft, i) && draft.get(LINES, i, PosTransactionLine.RETURN_OF_LINE_ID.name()) == null;
  }

  /** What each RETURN line brings back and what it is worth now; lines in order, several of one line taken together. */
  Priced price(UnitOfWork uow, RequestContext rc, Draft draft) {
    Map<Integer, Long> named = new LinkedHashMap<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      if (isReturn(draft, i)
          && draft.get(LINES, i, PosTransactionLine.RETURN_OF_LINE_ID.name()) instanceof Long id) {
        named.put(i, id);
      }
    }
    if (named.isEmpty()) {
      return Priced.NONE;
    }
    Map<Long, OriginalLine> byId = loadOriginals.load(uow, rc.companyId(), new LinkedHashSet<>(named.values()));
    Map<Integer, OriginalLine> originals = new LinkedHashMap<>();
    List<Integer> asked = new ArrayList<>();
    List<ReturnAsk> asks = new ArrayList<>();
    named.forEach((i, id) -> {
      OriginalLine o = byId.get(id);
      if (o == null) {
        return;
      }
      originals.put(i, o);
      BigDecimal quantity = draft.decimal(LINES, i, PosTransactionLine.QUANTITY.name());
      if (returnable(o) && quantity != null && quantity.signum() > 0) {
        asked.add(i);
        asks.add(new ReturnAsk(o.postedLineId(), quantity));
      }
    });
    Map<Integer, ReturnQuote> quotes = new LinkedHashMap<>();
    if (!asks.isEmpty()) {
      List<ReturnQuote> answered = sales.quoteReturns(uow, rc.companyId(), asks);
      for (int k = 0; k < asked.size(); k++) {
        if (answered.get(k) != null) {
          quotes.put(asked.get(k), answered.get(k));
        }
      }
    }
    return new Priced(originals, quotes);
  }

  static boolean returnable(OriginalLine o) {
    return o.lineKind() == LineKind.SALE && o.status() == TransactionStatus.COMPLETED && o.postedLineId() != null;
  }

  /** The fields a RETURN line takes from the line it brings back. */
  static void fill(Draft draft, Priced priced, Object cartLocationId) {
    for (int i = 0; i < draft.size(LINES); i++) {
      if (!isReturn(draft, i)) {
        continue;
      }
      draft.set(LINES, i, PosTransactionLine.PRICE_UNIT_PRICE.name(), null);
      draft.set(LINES, i, PosTransactionLine.LIST_PRICE.name(), null);
      if (draft.get(LINES, i, PosTransactionLine.LOCATION_ID.name()) == null && cartLocationId != null) {
        draft.set(LINES, i, PosTransactionLine.LOCATION_ID.name(), cartLocationId);
      }
      OriginalLine o = priced.originals().get(i);
      if (o != null && draft.stored(LINES, i, PosTransactionLine.PRODUCT_ID.name()) == null) {
        draft.set(LINES, i, PosTransactionLine.PRODUCT_ID.name(), o.productId());
      }
      ReturnQuote q = priced.quotes().get(i);
      if (q == null) {
        continue;
      }
      draft.set(LINES, i, PosTransactionLine.DESCRIPTION.name(), q.description());
      draft.set(LINES, i, PosTransactionLine.UNIT_OF_MEASURE_ID.name(), q.unitOfMeasureId());
      draft.set(LINES, i, PosTransactionLine.UNIT_QUANTITY.name(), q.unitQuantity());
      draft.set(LINES, i, PosTransactionLine.STOCK_QUANTITY.name(), q.stockQuantity());
      draft.set(LINES, i, PosTransactionLine.TAX_CATEGORY_CODE.name(), q.taxCategoryCode());
      draft.set(LINES, i, PosTransactionLine.SALES_STAFF_ID.name(), q.salesStaffId());
      draft.set(LINES, i, PosTransactionLine.UNIT_PRICE.name(), q.unitPrice());
    }
  }

  /**
   * A RETURN line's amounts, negative, and its taxes added to {@code byKind};
   * null when it can't be priced (validate says why).
   */
  static Money amounts(Draft draft, int i, Priced priced, Currency currency, Map<TaxKind, Money> byKind) {
    ReturnQuote q = priced.quotes().get(i);
    Money zero = Money.zero(currency);
    draft.set(LINES, i, PosTransactionLine.ORDER_DISCOUNT_AMOUNT.name(), zero);
    if (q == null || q.exceeds() || q.amount() == null) {
      draft.set(LINES, i, PosTransactionLine.LINE_AMOUNT.name(), null);
      draft.set(LINES, i, PosTransactionLine.TAX_AMOUNT.name(), null);
      return null;
    }
    Money amount = Money.of(q.amount(), currency).negate();
    draft.set(LINES, i, PosTransactionLine.LINE_AMOUNT.name(), amount);
    draft.set(LINES, i, PosTransactionLine.TAX_AMOUNT.name(), Money.of(q.taxAmount(), currency).negate());
    q.taxes().forEach((kind, tax) -> byKind.merge(kind, Money.of(tax, currency).negate(), Money::plus));
    return amount;
  }

  /** The total of the RETURN lines' taxes, negative. */
  static Money taxTotal(Draft draft, Priced priced, Currency currency) {
    Money total = Money.zero(currency);
    for (Map.Entry<Integer, ReturnQuote> e : priced.quotes().entrySet()) {
      if (draft.get(LINES, e.getKey(), PosTransactionLine.TAX_AMOUNT.name()) != null) {
        total = total.minus(Money.of(e.getValue().taxAmount(), currency));
      }
    }
    return total;
  }

  // ---- validate ----

  void validate(UnitOfWork uow, RequestContext rc, Draft draft, SiteInfo site, Validation v) {
    Priced priced = price(uow, rc, draft);
    boolean sales = false;
    boolean returns = false;
    Map<String, Long> newLocations = new LinkedHashMap<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      String at = LINES + "[" + i + "].";
      boolean isReturn = isReturn(draft, i);
      returns |= isReturn;
      sales |= !isReturn;
      Object returnOf = draft.get(LINES, i, PosTransactionLine.RETURN_OF_LINE_ID.name());
      Object location = draft.get(LINES, i, PosTransactionLine.LOCATION_ID.name());
      if (!isReturn) {
        if (returnOf != null) {
          v.add(at + PosTransactionLine.RETURN_OF_LINE_ID.name(), "NOT_APPLICABLE", "only a return brings a line back");
        }
        if (location != null) {
          v.add(at + PosTransactionLine.LOCATION_ID.name(), "NOT_APPLICABLE",
              "a sale takes its goods from the cart's location");
        }
        continue;
      }
      if (returnOf != null) {
        OriginalLine o = priced.originals().get(i);
        if (o == null || !returnable(o)) {
          v.add(at + PosTransactionLine.RETURN_OF_LINE_ID.name(), "NOT_RETURNABLE",
              "not a line of a completed sale");
        } else {
          ReturnQuote q = priced.quotes().get(i);
          if (q != null && q.exceeds()) {
            String remaining = q.remaining().stripTrailingZeros().toPlainString();
            v.add(at + PosTransactionLine.QUANTITY.name(), "RETURN_EXCEEDS_SOLD", "only " + remaining
                + " of line " + o.lineNo() + " of receipt " + o.receiptNo() + " may still come back",
                Validation.params("remaining", q.remaining(), "lineNo", o.lineNo()));
          } else if (q == null && draft.get(LINES, i, PosTransactionLine.QUANTITY.name()) instanceof BigDecimal qty
              && qty.signum() > 0) {
            v.add(at + PosTransactionLine.RETURN_OF_LINE_ID.name(), "NOT_RETURNABLE",
                "not a line of a completed sale");
          }
        }
      }
      for (String f : List.of(PosTransactionLine.DISCOUNT_PERCENT.name(), PosTransactionLine.DISCOUNT_AMOUNT.name(),
          PosTransactionLine.DISCOUNT_REASON_CODE.name(), PosTransactionLine.PRICE_OVERRIDE_REASON_CODE.name())) {
        Object value = draft.get(LINES, i, f);
        if (value != null && !(value instanceof BigDecimal d && d.signum() == 0)) {
          v.add(at + f, "NOT_APPLICABLE", "a return is credited at the price paid");
        }
      }
      if (location instanceof Long id && !id.equals(draft.stored(LINES, i, PosTransactionLine.LOCATION_ID.name()))) {
        newLocations.put(at + PosTransactionLine.LOCATION_ID.name(), id);
      }
    }
    if (returns && !sales) {
      for (String f : List.of(PosTransaction.DISCOUNT_PERCENT.name(), PosTransaction.DISCOUNT_AMOUNT.name(),
          PosTransaction.DISCOUNT_REASON_CODE.name())) {
        Object value = draft.get(f);
        if (value != null && !(value instanceof BigDecimal d && d.signum() == 0)) {
          v.add(f, "NOT_APPLICABLE", "the cart's discount is its sales': a cart of returns takes none");
        }
      }
    }
    checkLocations(uow, rc, site, newLocations, v);
  }

  private void checkLocations(UnitOfWork uow, RequestContext rc, SiteInfo site, Map<String, Long> named,
      Validation v) {
    if (named.isEmpty()) {
      return;
    }
    Set<Long> ids = new LinkedHashSet<>(named.values());
    Map<Long, LocationInfo> locations = inventory.locations(uow, rc.companyId(), ids);
    named.forEach((at, id) -> {
      LocationInfo l = locations.get(id);
      if (l == null) {
        v.add(at, "NOT_FOUND", "no location " + id);
      } else if (site != null && l.siteId() != site.id()) {
        v.add(at, "LOCATION_OF_ANOTHER_SITE", "location " + l.code() + " is not at " + site.code(),
            Validation.params("code", l.code(), "siteCode", site.code()));
      } else if (!l.isEnabled()) {
        v.add(at, "LOCATION_DISABLED", "location " + l.code() + " is disabled",
            Validation.params("code", l.code()));
      }
    });
  }
}
