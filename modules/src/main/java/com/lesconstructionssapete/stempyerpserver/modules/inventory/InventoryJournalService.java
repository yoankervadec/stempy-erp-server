package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository.LocationRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindCompanyPolicyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindOnHandOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindPostingLocationsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductUnits;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.UnitInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

/**
 * An inventory journal's rules (docs/ARCHITECTURE.md §30.8), on the whole
 * journal as it would be saved, on every save and POST .../calculate.
 *
 * <p>
 * calculate: numbers the lines, gives each its unit (the stock unit unless
 * it names one) and that unit's conversion (§33.17), and warns of a line that
 * would take stock below zero as things stand (NEGATIVE_STOCK, or
 * INSUFFICIENT_STOCK where the location blocks it: posting will refuse), the
 * journal's earlier lines counted, in the stock unit.
 *
 * <p>
 * validate: at least one line; per line, an INVENTORY product, a unit newly
 * chosen that the product is counted in and that is enabled (any of its
 * units, sellable or not), an enabled location, a quantity other than zero,
 * above zero on an OPENING line, and a unit cost only on incoming stock. A
 * quantity keeps up to 4 decimals in any unit: journals don't check the
 * unit's decimals (decided 2026-12-19). Posting checks the rest again, in
 * the ledger.
 */
public class InventoryJournalService implements DocumentRules {

  static final String LINES = InventoryJournal.LINES_REL.name();

  private final ItemsApi items;
  private final FindPostingLocationsOperation findLocations;
  private final FindOnHandOperation findOnHand;
  private final FindCompanyPolicyOperation findCompanyPolicy;

  InventoryJournalService(ItemsApi items, FindPostingLocationsOperation findLocations,
      FindOnHandOperation findOnHand, FindCompanyPolicyOperation findCompanyPolicy) {
    this.items = items;
    this.findLocations = findLocations;
    this.findOnHand = findOnHand;
    this.findCompanyPolicy = findCompanyPolicy;
  }

  // ---- record rules ----

  /** A new journal is dated the work date: the session's, else the company's today (§23.15 C13). */
  @Override
  public Map<String, Object> defaults(UnitOfWork uow, RequestContext rc) {
    return Map.of(InventoryJournal.POSTING_DATE.name(), rc.workDate());
  }

  @Override
  public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return posted(row) ? Set.of(RecordRules.ALL) : Set.of();
  }

  @Override
  public boolean canUpdate(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !posted(row);
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !posted(row);
  }

  static boolean posted(Map<String, Object> row) {
    return !JournalStatus.DRAFT.name().equals(String.valueOf(row.get(InventoryJournal.STATUS.name())));
  }

  // ---- calculate ----

  @Override
  public void calculate(UnitOfWork uow, RequestContext rc, Draft draft) {
    int n = draft.size(LINES);
    Set<Long> productIds = new LinkedHashSet<>();
    Set<Long> locationIds = new LinkedHashSet<>();
    for (int i = 0; i < n; i++) {
      draft.set(LINES, i, InventoryJournalLine.LINE_NO.name(), (long) i + 1);
      if (draft.get(LINES, i, InventoryJournalLine.PRODUCT_ID.name()) instanceof Long p
          && draft.get(LINES, i, InventoryJournalLine.LOCATION_ID.name()) instanceof Long l) {
        productIds.add(p);
        locationIds.add(l);
      }
    }
    if (productIds.isEmpty()) {
      return;
    }
    Map<Long, ProductUnits> units = items.units(uow, rc.companyId(), productIds);
    Map<Integer, UnitConversion> conversions = new HashMap<>();
    for (int i = 0; i < n; i++) {
      if (draft.get(LINES, i, InventoryJournalLine.PRODUCT_ID.name()) instanceof Long p
          && units.get(p) instanceof ProductUnits u) {
        UnitConversion c = fillUnit(draft, i, u);
        if (c != null) {
          conversions.put(i, c);
        }
      }
    }
    Map<List<Long>, BigDecimal> onHand = new HashMap<>(findOnHand.execute(uow,
        new FindOnHandOperation.Input(rc.companyId(), productIds, locationIds)));
    Map<Long, LocationRow> locations = findLocations.execute(uow,
        new FindPostingLocationsOperation.Input(rc.companyId(), locationIds));
    Optional<NegativeStockPolicy> companyPolicy = findCompanyPolicy.execute(uow, rc.companyId());
    for (int i = 0; i < n; i++) {
      Object p = draft.get(LINES, i, InventoryJournalLine.PRODUCT_ID.name());
      Object l = draft.get(LINES, i, InventoryJournalLine.LOCATION_ID.name());
      BigDecimal given = draft.decimal(LINES, i, InventoryJournalLine.QUANTITY.name());
      if (!(p instanceof Long productId) || !(l instanceof Long locationId) || given == null
          || !locations.containsKey(locationId) || !conversions.containsKey(i)) {
        continue;
      }
      BigDecimal q = conversions.get(i).toStock(given);
      List<Long> key = List.of(productId, locationId);
      BigDecimal after = onHand.getOrDefault(key, BigDecimal.ZERO).add(q);
      onHand.put(key, after);
      if (q.signum() >= 0 || after.signum() >= 0) {
        continue;
      }
      NegativeStockPolicy policy = InventoryPostingService.policy(locations.get(locationId).negativePolicy(),
          companyPolicy);
      String field = LINES + "[" + i + "]." + InventoryJournalLine.QUANTITY.name();
      Map<String, Object> params = Map.of("onHand", after.stripTrailingZeros().toPlainString());
      if (policy == NegativeStockPolicy.BLOCK) {
        draft.warn(field, "INSUFFICIENT_STOCK", "the location refuses stock below zero: posting will refuse it",
            params);
      } else if (policy != NegativeStockPolicy.ALLOW) {
        draft.warn(field, "NEGATIVE_STOCK", "stock goes below zero", params);
      }
    }
  }

  /**
   * A product line's unit (the one it names, else the stock unit; a line
   * changing product without naming another unit: the new product's stock
   * unit) and its conversion: the line's own while its product and unit
   * stay, else the product's for that unit; null for a unit the product
   * isn't counted in (validate: NOT_A_PRODUCT_UNIT).
   */
  private static UnitConversion fillUnit(Draft draft, int i, ProductUnits u) {
    String unitField = InventoryJournalLine.UNIT_OF_MEASURE_ID.name();
    boolean productChanged = changed(draft, i, InventoryJournalLine.PRODUCT_ID.name());
    Object named = draft.get(LINES, i, unitField);
    if (!(named instanceof Long) || productChanged && named.equals(draft.stored(LINES, i, unitField))) {
      draft.set(LINES, i, unitField, u.stockUnitId());
    }
    long unitId = (Long) draft.get(LINES, i, unitField);
    UnitConversion conversion;
    if (!productChanged && !changed(draft, i, unitField)
        && draft.stored(LINES, i, InventoryJournalLine.UNIT_QUANTITY.name()) instanceof BigDecimal uq
        && draft.stored(LINES, i, InventoryJournalLine.STOCK_QUANTITY.name()) instanceof BigDecimal sq) {
      conversion = UnitConversion.of(uq, sq);
    } else {
      conversion = u.unit(unitId).map(UnitInfo::conversion).orElse(null);
    }
    if (conversion != null) {
      draft.set(LINES, i, InventoryJournalLine.UNIT_QUANTITY.name(), conversion.unitQuantity());
      draft.set(LINES, i, InventoryJournalLine.STOCK_QUANTITY.name(), conversion.stockQuantity());
    }
    return conversion;
  }

  /** A line saved with another value of {@code field} than it now has. */
  private static boolean changed(Draft draft, int i, String field) {
    Object stored = draft.stored(LINES, i, field);
    return stored != null && !stored.equals(draft.get(LINES, i, field));
  }

  // ---- validate ----

  @Override
  public void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    int n = draft.size(LINES);
    if (n == 0) {
      v.add(LINES, "NO_LINES", "a journal needs at least one line");
      return;
    }
    Set<Long> productIds = new LinkedHashSet<>();
    Set<Long> locationIds = new LinkedHashSet<>();
    for (int i = 0; i < n; i++) {
      if (draft.get(LINES, i, InventoryJournalLine.PRODUCT_ID.name()) instanceof Long p) {
        productIds.add(p);
      }
      if (draft.get(LINES, i, InventoryJournalLine.LOCATION_ID.name()) instanceof Long l) {
        locationIds.add(l);
      }
    }
    Map<Long, ProductInfo> products = productIds.isEmpty() ? Map.of()
        : items.products(uow, rc.companyId(), productIds);
    Map<Long, ProductUnits> units = productIds.isEmpty() ? Map.of()
        : items.units(uow, rc.companyId(), productIds);
    Map<Long, LocationRow> locations = findLocations.execute(uow,
        new FindPostingLocationsOperation.Input(rc.companyId(), locationIds));
    for (int i = 0; i < n; i++) {
      String at = LINES + "[" + i + "].";
      if (draft.get(LINES, i, InventoryJournalLine.PRODUCT_ID.name()) instanceof Long p
          && products.get(p) instanceof ProductInfo product) {
        if (!product.isInventory()) {
          v.add(at + InventoryJournalLine.PRODUCT_ID.name(), "NOT_AN_INVENTORY_PRODUCT",
              product.productNo() + " isn't stocked", Validation.params("type", product.type()));
        } else if (units.get(p) instanceof ProductUnits u) {
          checkUnit(draft, i, product, u, v);
        }
      }
      if (draft.get(LINES, i, InventoryJournalLine.LOCATION_ID.name()) instanceof Long l
          && locations.get(l) instanceof LocationRow location && !location.isEnabled()) {
        v.add(at + InventoryJournalLine.LOCATION_ID.name(), "LOCATION_DISABLED", "the location is disabled");
      }
      BigDecimal q = draft.decimal(LINES, i, InventoryJournalLine.QUANTITY.name());
      if (q == null) {
        continue;
      }
      String quantity = at + InventoryJournalLine.QUANTITY.name();
      if (q.signum() == 0) {
        v.add(quantity, "ZERO", "a line moves something");
      } else if (UnitConversion.of(draft.decimal(LINES, i, InventoryJournalLine.UNIT_QUANTITY.name()),
          draft.decimal(LINES, i, InventoryJournalLine.STOCK_QUANTITY.name())).toStock(q).signum() == 0) {
        v.add(quantity, "ZERO", "less than 0.0001 of the stock unit: the line would move nothing");
      } else if (q.signum() < 0) {
        if (JournalLineType.OPENING.name().equals(String.valueOf(
            draft.get(LINES, i, InventoryJournalLine.LINE_TYPE.name())))) {
          v.add(quantity, "MUST_BE_POSITIVE", "an opening balance brings stock in");
        }
        if (draft.get(LINES, i, InventoryJournalLine.UNIT_COST.name()) != null) {
          v.add(at + InventoryJournalLine.UNIT_COST.name(), "NOT_INCOMING",
              "outgoing stock goes out at the average cost");
        }
      }
    }
  }

  /**
   * A unit newly chosen (or kept through a change of product): one the
   * product is counted in (NOT_A_PRODUCT_UNIT) and enabled (UNIT_DISABLED).
   * A line already saved in it may stay.
   */
  private static void checkUnit(Draft draft, int i, ProductInfo product, ProductUnits u, Validation v) {
    String unitField = InventoryJournalLine.UNIT_OF_MEASURE_ID.name();
    if (!(draft.get(LINES, i, unitField) instanceof Long unitId)) {
      return;
    }
    boolean newUnit = draft.stored(LINES, i, unitField) == null || changed(draft, i, unitField)
        || changed(draft, i, InventoryJournalLine.PRODUCT_ID.name());
    if (!newUnit) {
      return;
    }
    String field = LINES + "[" + i + "]." + unitField;
    Optional<UnitInfo> unit = u.unit(unitId);
    if (unit.isEmpty()) {
      v.add(field, "NOT_A_PRODUCT_UNIT", "isn't a unit product " + product.productNo() + " is counted in",
          Validation.params("productNo", product.productNo()));
    } else if (!unit.get().isEnabled()) {
      v.add(field, "UNIT_DISABLED", "unit " + unit.get().code() + " is disabled",
          Validation.params("code", unit.get().code()));
    }
  }
}
