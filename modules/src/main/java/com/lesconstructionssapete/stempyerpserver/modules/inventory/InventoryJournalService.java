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
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * An inventory journal's rules (docs/ARCHITECTURE.md §30.8), on the whole
 * journal as it would be saved, on every save and POST .../calculate.
 *
 * <p>
 * calculate: numbers the lines, and warns of a line that would take stock
 * below zero as things stand (NEGATIVE_STOCK, or INSUFFICIENT_STOCK where
 * the location blocks it: posting will refuse), the journal's earlier lines
 * counted.
 *
 * <p>
 * validate: at least one line; per line, an INVENTORY product, an enabled
 * location, a quantity other than zero, above zero on an OPENING line, and a
 * unit cost only on incoming stock. Posting checks all of it again, in the
 * ledger.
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
    Map<List<Long>, BigDecimal> onHand = new HashMap<>(findOnHand.execute(uow,
        new FindOnHandOperation.Input(rc.companyId(), productIds, locationIds)));
    Map<Long, LocationRow> locations = findLocations.execute(uow,
        new FindPostingLocationsOperation.Input(rc.companyId(), locationIds));
    Optional<NegativeStockPolicy> companyPolicy = findCompanyPolicy.execute(uow, rc.companyId());
    for (int i = 0; i < n; i++) {
      Object p = draft.get(LINES, i, InventoryJournalLine.PRODUCT_ID.name());
      Object l = draft.get(LINES, i, InventoryJournalLine.LOCATION_ID.name());
      BigDecimal q = draft.decimal(LINES, i, InventoryJournalLine.QUANTITY.name());
      if (!(p instanceof Long productId) || !(l instanceof Long locationId) || q == null
          || !locations.containsKey(locationId)) {
        continue;
      }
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
    Map<Long, LocationRow> locations = findLocations.execute(uow,
        new FindPostingLocationsOperation.Input(rc.companyId(), locationIds));
    for (int i = 0; i < n; i++) {
      String at = LINES + "[" + i + "].";
      if (draft.get(LINES, i, InventoryJournalLine.PRODUCT_ID.name()) instanceof Long p
          && products.get(p) instanceof ProductInfo product && !product.isInventory()) {
        v.add(at + InventoryJournalLine.PRODUCT_ID.name(), "NOT_AN_INVENTORY_PRODUCT",
            product.productNo() + " isn't stocked", Validation.params("type", product.type()));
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
}
