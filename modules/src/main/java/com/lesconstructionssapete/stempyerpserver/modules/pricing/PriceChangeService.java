package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductUnits;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.PendingPrice;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.PriceRow;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindPendingPricesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindRegularPricesOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A price change's rules (docs/ARCHITECTURE.md §32.4), on the whole change as
 * it would be saved, on every save and POST .../calculate.
 *
 * <p>
 * calculate: numbers the lines; per line, the product's currency and price
 * unit, the price it would replace on the effective date as things stand
 * (applied prices and other approved changes), the change in percent, the
 * product's cost (per its stock unit) and the margin at the new price,
 * against that cost converted to the price unit (§33.17); a line without a
 * new price gets the current one.
 * Warns of a date already past (approval refuses
 * it), a price below cost, a price that doesn't change, a disabled product.
 *
 * <p>
 * validate: at least one line, each product once. Only a draft is changed or
 * deleted; approval checks everything again.
 */
public class PriceChangeService implements DocumentRules {

  static final String LINES = PriceChange.LINES_REL.name();

  /** A unit cost's decimals (products.unit_cost). */
  private static final int COST_SCALE = 6;

  private final ItemsApi items;
  private final CompanyApi company;
  private final FindRegularPricesOperation findRegular;
  private final FindPendingPricesOperation findPending;

  PriceChangeService(ItemsApi items, CompanyApi company, FindRegularPricesOperation findRegular,
      FindPendingPricesOperation findPending) {
    this.items = items;
    this.company = company;
    this.findRegular = findRegular;
    this.findPending = findPending;
  }

  // ---- record rules ----

  /** A new change takes effect on the work date unless told otherwise. */
  @Override
  public Map<String, Object> defaults(UnitOfWork uow, RequestContext rc) {
    return Map.of(PriceChange.EFFECTIVE_DATE.name(), rc.workDate());
  }

  @Override
  public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return draft(row) ? Set.of() : Set.of(RecordRules.ALL);
  }

  @Override
  public boolean canUpdate(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return draft(row);
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return draft(row);
  }

  /** Shelf labels print once approved, and not for a cancelled change (PriceChangeLabelsService). */
  @Override
  public boolean canPrint(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return printable(row);
  }

  static boolean printable(Map<String, Object> row) {
    String status = String.valueOf(row.get(PriceChange.STATUS.name()));
    return PriceChangeStatus.APPROVED.name().equals(status) || PriceChangeStatus.APPLIED.name().equals(status);
  }

  static boolean draft(Map<String, Object> row) {
    return PriceChangeStatus.DRAFT.name().equals(String.valueOf(row.get(PriceChange.STATUS.name())));
  }

  static boolean approved(Map<String, Object> row) {
    return PriceChangeStatus.APPROVED.name().equals(String.valueOf(row.get(PriceChange.STATUS.name())));
  }

  // ---- calculate ----

  @Override
  public void calculate(UnitOfWork uow, RequestContext rc, Draft draft) {
    int n = draft.size(LINES);
    LocalDate date = draft.get(PriceChange.EFFECTIVE_DATE.name()) instanceof LocalDate d ? d : rc.today();
    if (date.isBefore(rc.today())) {
      draft.warn(PriceChange.EFFECTIVE_DATE.name(), "DATE_IN_PAST",
          "the date is past: approval will refuse it (prices already charged don't change)",
          Map.of("today", rc.today()));
    }
    Set<Long> productIds = new LinkedHashSet<>();
    for (int i = 0; i < n; i++) {
      draft.set(LINES, i, PriceChangeLine.LINE_NO.name(), (long) i + 1);
      if (draft.get(LINES, i, PriceChangeLine.PRODUCT_ID.name()) instanceof Long p) {
        productIds.add(p);
      }
    }
    if (productIds.isEmpty()) {
      return;
    }
    Map<Long, ProductInfo> products = items.products(uow, rc.companyId(), productIds);
    Map<Long, ProductUnits> units = items.units(uow, rc.companyId(), productIds);
    Map<Long, BigDecimal> currentPrices = currentPrices(uow, rc.companyId(), products, date, draft.id().orElse(null));
    Optional<Long> baseCurrency = company.baseCurrencyId(uow, rc.companyId());

    for (int i = 0; i < n; i++) {
      String at = LINES + "[" + i + "].";
      ProductInfo p = draft.get(LINES, i, PriceChangeLine.PRODUCT_ID.name()) instanceof Long id
          ? products.get(id) : null;
      if (p == null) {
        continue;
      }
      draft.set(LINES, i, PriceChangeLine.CURRENCY_ID.name(), p.currencyId());
      draft.set(LINES, i, PriceChangeLine.PRICE_UNIT_ID.name(), p.priceUnitId());
      BigDecimal current = currentPrices.get(p.id());
      draft.set(LINES, i, PriceChangeLine.CURRENT_PRICE.name(), current);
      boolean sameCurrency = baseCurrency.isPresent() && baseCurrency.get() == p.currencyId();
      // the prices are per the price unit, the cost per the stock unit: compared per the price unit
      ProductUnits u = units.get(p.id());
      BigDecimal cost = !sameCurrency || p.unitCost() == null ? null
          : u == null ? p.unitCost() : u.price().conversion().costFromStock(p.unitCost(), COST_SCALE);
      draft.set(LINES, i, PriceChangeLine.UNIT_COST.name(), p.unitCost());
      BigDecimal next = draft.decimal(LINES, i, PriceChangeLine.NEW_PRICE.name());
      if (next == null && current != null) {
        // a line added without a price starts at the one it would replace (the fill actions add lines so)
        next = current;
        draft.set(LINES, i, PriceChangeLine.NEW_PRICE.name(), next);
      }
      draft.set(LINES, i, PriceChangeLine.CHANGE_PERCENT.name(), PriceMath.changePercent(current, next));
      draft.set(LINES, i, PriceChangeLine.MARGIN_PERCENT.name(), PriceMath.marginPercent(next, cost));
      if (!p.isEnabled()) {
        draft.warn(at + PriceChangeLine.PRODUCT_ID.name(), "PRODUCT_DISABLED", "product " + p.productNo()
            + " is disabled", Map.of("productNo", p.productNo()));
      }
      if (next == null) {
        continue;
      }
      if (cost != null && next.compareTo(cost) < 0) {
        // the cost itself only to who may see it (ItemsApi.COST_READ); "below cost" to anyone pricing
        String shown = cost.stripTrailingZeros().toPlainString();
        String priceUnitCode = u == null ? "" : u.price().code();
        boolean seesCost = rc.hasPermission(ItemsApi.COST_READ);
        draft.warn(at + PriceChangeLine.NEW_PRICE.name(), "BELOW_COST",
            seesCost ? "below the product's cost of " + shown + " per " + priceUnitCode
                : "below the product's cost",
            seesCost ? Map.of("unitCost", shown, "code", priceUnitCode) : Map.of());
      }
      if (current != null && next.compareTo(current) == 0) {
        draft.warn(at + PriceChangeLine.NEW_PRICE.name(), "NO_CHANGE", "the price doesn't change", Map.of());
      }
    }
  }

  /**
   * Each product's regular price on {@code date} as things stand: the applied
   * price in force, or an approved change not applied yet dated up to it,
   * else the product's unitAmount. Shared by calculate and the fill actions.
   *
   * @param excludeChangeId the change being edited, whose own lines don't count; null for none
   */
  Map<Long, BigDecimal> currentPrices(UnitOfWork uow, long companyId, Map<Long, ProductInfo> products,
      LocalDate date, Long excludeChangeId) {
    if (products.isEmpty()) {
      return Map.of();
    }
    Set<Long> ids = products.keySet();
    Map<Long, PriceRow> regular = findRegular.execute(uow, new FindRegularPricesOperation.Input(companyId, ids, date));
    Map<Long, List<PendingPrice>> pending = new HashMap<>();
    findPending.execute(uow, new FindPendingPricesOperation.Input(companyId, ids, date, excludeChangeId))
        .forEach(p -> pending.computeIfAbsent(p.productId(), k -> new ArrayList<>()).add(p));
    Map<Long, BigDecimal> out = new HashMap<>();
    products.values().forEach(p -> {
      BigDecimal price = PriceMath.asThingsStand(regular.get(p.id()), pending.getOrDefault(p.id(), List.of()),
          p.unitAmount());
      if (price != null) {
        out.put(p.id(), price);
      }
    });
    return out;
  }

  // ---- validate ----

  @Override
  public void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    int n = draft.size(LINES);
    if (n == 0) {
      v.add(LINES, "NO_LINES", "a price change needs at least one line");
      return;
    }
    Set<Long> seen = new LinkedHashSet<>();
    for (int i = 0; i < n; i++) {
      if (draft.get(LINES, i, PriceChangeLine.PRODUCT_ID.name()) instanceof Long p && !seen.add(p)) {
        v.add(LINES + "[" + i + "]." + PriceChangeLine.PRODUCT_ID.name(), "DUPLICATE_PRODUCT",
            "the product is already on another line");
      }
    }
  }
}
