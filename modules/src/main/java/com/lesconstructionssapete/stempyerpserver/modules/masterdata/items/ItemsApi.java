package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

/**
 * Public API of the items module, published in the ServiceRegistry: what a
 * document line (a sales invoice line, docs/ARCHITECTURE.md §28.3) starts
 * from, read in the caller's transaction. No permission is checked: the
 * calling module checked its own.
 */
public interface ItemsApi {

  /**
   * Who may see what products cost: their unit cost, and every cost or
   * margin derived from it on other resources (price change lines, inventory
   * journal lines). One permission for the group (docs/ARCHITECTURE.md §16.3): a field
   * declares it with {@code .readPermission(ItemsApi.COST_READ)}. Without it
   * those fields are left out of reads, refused in filters, sorts and writes.
   */
  String COST_READ = PermissionRegistry.fieldRead("masterdata.product", "cost");

  /** The live products of the company among {@code ids}, by id; ids that aren't one are left out. */
  Map<Long, ProductInfo> products(UnitOfWork uow, long companyId, Collection<Long> ids);

  /**
   * For any line that counts a product in one of its units (docs/ARCHITECTURE.md
   * §33.17): a sale, a credit, an inventory journal, later a purchase. Each
   * live product of the company among {@code productIds}, by id, with its
   * stock unit, its other units and their conversions, and its sales and
   * price units. Ids that aren't one are left out. The line copies the
   * conversion it is made with (unitQuantity, stockQuantity) and keeps it.
   */
  Map<Long, ProductUnits> units(UnitOfWork uow, long companyId, Collection<Long> productIds);

  /**
   * For pricing's fill actions (docs/ARCHITECTURE.md §32.4): the ids of the
   * category's enabled live products, by product number, at most
   * {@code limit}; none when the category isn't the company's.
   */
  List<Long> productIdsInCategory(UnitOfWork uow, long companyId, long categoryId, int limit);

  /**
   * For the POS and document lines (docs/ARCHITECTURE.md §32.8, §33.4): what
   * a scanned or typed code is, a live barcode of a live product (12- and
   * 13-digit forms of one GTIN match), else a live product's number. The
   * product may be disabled: the caller decides.
   */
  Optional<CodeMatch> findByCode(UnitOfWork uow, long companyId, String code);

  /**
   * For the register catalog (docs/ARCHITECTURE.md §33.17): the company's
   * products, barcodes and product categories changed after a position each,
   * deleted and disabled ones included, in that order, at most {@code limit}
   * of each. A new current price ({@link #setCurrentPrice}) is a change of
   * its product.
   */
  CatalogChanges catalogChanges(UnitOfWork uow, long companyId, CatalogPosition products, CatalogPosition barcodes,
      CatalogPosition categories, int limit);

  /** A place in a list ordered by changedAt, then id: what comes after it is asked. */
  record CatalogPosition(Instant changedAt, long id) {
  }

  record CatalogChanges(List<CatalogProduct> products, List<CatalogBarcode> barcodes,
      List<CatalogCategory> categories) {

    public CatalogChanges {
      products = List.copyOf(products);
      barcodes = List.copyOf(barcodes);
      categories = List.copyOf(categories);
    }
  }

  /** A row of the register catalog, with its position. */
  interface CatalogRow {

    long id();

    Instant changedAt();
  }

  /**
   * A product as the register keeps it; deleted: gone (drop it), changedAt:
   * its updated_at (a change of its units is a change of the product).
   * unitOfMeasureId and unitCode are its stock unit; salesUnitId the unit a
   * product number scans in; units the ones it sells in, the stock unit
   * included when it does; unitAmount its current price per its price unit,
   * in currencyId.
   */
  record CatalogProduct(long id, String productNo, String name, ProductType type, long productCategoryId,
      long unitOfMeasureId, String unitCode, long salesUnitId, List<CatalogUnit> units, String taxCategoryCode,
      BigDecimal unitAmount, long currencyId, boolean isEnabled, boolean isDeleted, Instant changedAt)
      implements CatalogRow {

    public CatalogProduct {
      units = List.copyOf(units);
    }

    public CatalogProduct withUnits(List<CatalogUnit> sellable) {
      return new CatalogProduct(id, productNo, name, type, productCategoryId, unitOfMeasureId, unitCode,
          salesUnitId, sellable, taxCategoryCode, unitAmount, currencyId, isEnabled, isDeleted, changedAt);
    }
  }

  /** A product category as the register keeps it, to browse by; name is its description. */
  record CatalogCategory(long id, String code, String name, boolean isEnabled, boolean isDeleted, Instant changedAt)
      implements CatalogRow {
  }

  /**
   * A unit a product sells in, for the till (§33.17): "unitQuantity of it =
   * stockQuantity of the stock unit", the decimals a quantity of it may have,
   * and whether the unit is enabled (a disabled one starts no line).
   */
  record CatalogUnit(long unitOfMeasureId, String code, int decimals, BigDecimal unitQuantity,
      BigDecimal stockQuantity, boolean isEnabled) {
  }

  /**
   * A barcode as the register keeps it: lookupKey is what a scan matches
   * (Gtin.lookupKey); quantity how many of unitOfMeasureId one scan is (null:
   * the product's sales unit).
   */
  record CatalogBarcode(long id, long productId, String barcode, String lookupKey, BigDecimal quantity,
      Long unitOfMeasureId, boolean isEnabled, boolean isDeleted, Instant changedAt) implements CatalogRow {
  }

  /**
   * @param quantity        how many of {@code unitOfMeasureId} one scan stands for (1 for a product number)
   * @param unitOfMeasureId the unit the scan is in: the barcode's, else the product's sales unit
   * @param barcode         the barcode as stored; null when the code was a product number
   */
  record CodeMatch(long productId, BigDecimal quantity, long unitOfMeasureId, String barcode) {
  }

  /**
   * One unit a product is counted in (docs/ARCHITECTURE.md §33.17).
   *
   * @param code       the unit's code (PC, FBM)
   * @param decimals   the decimals a quantity in it may have (0 to 4)
   * @param conversion its ratio to the stock unit; UnitConversion.ONE for the stock unit
   * @param isEnabled  whether the unit of measure itself is enabled: a new line refuses a disabled one
   */
  record UnitInfo(long unitOfMeasureId, String code, int decimals, UnitConversion conversion, boolean isSellable,
      boolean isPurchasable, boolean isEnabled) {

    /** Whether {@code quantity} has no more decimals than this unit allows. */
    public boolean fits(BigDecimal quantity) {
      return UnitConversion.fits(quantity, decimals);
    }
  }

  /**
   * A product's units: the stock unit first, then its other units in the
   * order they were added.
   *
   * @param stockUnitId what inventory counts in, ratio 1 = 1
   * @param salesUnitId what a search or a barcode without a unit puts on a sales line
   * @param priceUnitId what its prices (PricingApi, unitAmount) are per one of
   */
  record ProductUnits(long productId, long stockUnitId, long salesUnitId, long priceUnitId, List<UnitInfo> units) {

    public ProductUnits {
      units = List.copyOf(units);
    }

    /** The unit among the product's, if it is one. */
    public Optional<UnitInfo> unit(long unitOfMeasureId) {
      return units.stream().filter(u -> u.unitOfMeasureId() == unitOfMeasureId).findFirst();
    }

    public UnitInfo stock() {
      return unit(stockUnitId).orElseThrow();
    }

    public UnitInfo sales() {
      return unit(salesUnitId).orElseThrow();
    }

    public UnitInfo price() {
      return unit(priceUnitId).orElseThrow();
    }

    /**
     * A price per one of the price unit (PricingApi's, unitAmount) as a price
     * per one of {@code unit}, rounded to the cent once when they differ.
     */
    public BigDecimal priceIn(UnitInfo unit, BigDecimal pricePerPriceUnit) {
      return unit.conversion().priceFrom(pricePerPriceUnit, price().conversion());
    }
  }

  /**
   * For a later module that points at products (inventory's entries and
   * product sites): a product such a check finds in use can't be deleted
   * (409 RECORD_LOCKED, and {@code _meta.can.delete} false). Call it while
   * the server starts (registerServices), never per request.
   */
  void addUsageCheck(UsageCheck check);

  /**
   * For inventory: a product such a check finds with stock movements keeps
   * its type (422 {@code type: LOCKED}, and {@code type} in
   * {@code _meta.locked}). Call it while the server starts.
   */
  void addStockCheck(UsageCheck check);

  /**
   * For pricing (docs/ARCHITECTURE.md §32.4): sets the product's current
   * regular price, {@code unitAmount}, when a price change takes effect, and
   * audits it on the product (UPDATED, with the change's number). The field
   * is otherwise immutable. False when the product is not a live product of
   * the company.
   */
  boolean setCurrentPrice(UnitOfWork uow, PriceUpdate update);

  /**
   * @param source what set it, e.g. the price change's number, kept in the
   *               audit entry
   */
  record PriceUpdate(long companyId, long productId, BigDecimal unitAmount, long userId, String requestId,
      Instant at, String source) {
  }

  /** Whether something of the registering module points at the product, in the caller's transaction. */
  @FunctionalInterface
  interface UsageCheck {
    boolean isUsed(UnitOfWork uow, long companyId, long productId);
  }

  /**
   * @param unitOfMeasureId the stock unit
   * @param salesUnitId     the unit a sales line starts in (units(...) gives its conversion)
   * @param priceUnitId     the unit unitAmount and its dated prices are per one of
   * @param unitAmount      the price, in {@code currencyId}, 4 decimals
   * @param currencyCode    that currency's ISO code (CAD)
   * @param taxCategoryCode STANDARD, ZERO_RATED, EXEMPT...
   * @param type            INVENTORY, NON_INVENTORY or SERVICE (docs/ARCHITECTURE.md §30.2)
   * @param unitCost        the fallback cost in the base currency, 6 decimals; null when none was set
   * @param primaryBarcode  the barcode shelf labels print (docs/ARCHITECTURE.md §32.8); null when it has none
   */
  record ProductInfo(long id, String productNo, String name, long unitOfMeasureId, long salesUnitId,
      long priceUnitId, BigDecimal unitAmount,
      long currencyId, String currencyCode, long productCategoryId, String taxCategoryCode, ProductType type,
      BigDecimal unitCost, boolean isEnabled, String primaryBarcode) {

    /** Whether the product has stock: only INVENTORY products do. */
    public boolean isInventory() {
      return type == ProductType.INVENTORY;
    }
  }
}
