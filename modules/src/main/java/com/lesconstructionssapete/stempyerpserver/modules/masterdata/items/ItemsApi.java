package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;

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
   * products and barcodes changed after a position each (changedAt, then id),
   * deleted and disabled ones included, in that order, at most {@code limit}
   * of each. Prices are not in it: the cart's calculation gives them.
   */
  CatalogChanges catalogChanges(UnitOfWork uow, long companyId, Instant productsAfter, long productsAfterId,
      Instant barcodesAfter, long barcodesAfterId, int limit);

  record CatalogChanges(List<CatalogProduct> products, List<CatalogBarcode> barcodes) {

    public CatalogChanges {
      products = List.copyOf(products);
      barcodes = List.copyOf(barcodes);
    }
  }

  /** A product as the register keeps it; deleted: gone (drop it), changedAt: its updated_at. */
  record CatalogProduct(long id, String productNo, String name, ProductType type, long unitOfMeasureId,
      String unitCode, String taxCategoryCode, boolean isEnabled, boolean isDeleted, Instant changedAt) {
  }

  /** A barcode as the register keeps it: lookupKey is what a scan matches (Gtin.lookupKey). */
  record CatalogBarcode(long id, long productId, String barcode, String lookupKey, BigDecimal quantity,
      boolean isEnabled, boolean isDeleted, Instant changedAt) {
  }

  /**
   * @param quantity units of the product one scan stands for (1 for a product number)
   * @param barcode  the barcode as stored; null when the code was a product number
   */
  record CodeMatch(long productId, BigDecimal quantity, String barcode) {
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
   * @param unitAmount      the price, in {@code currencyId}, 4 decimals
   * @param currencyCode    that currency's ISO code (CAD)
   * @param taxCategoryCode STANDARD, ZERO_RATED, EXEMPT...
   * @param type            INVENTORY, NON_INVENTORY or SERVICE (docs/ARCHITECTURE.md §30.2)
   * @param unitCost        the fallback cost in the base currency, 6 decimals; null when none was set
   * @param primaryBarcode  the barcode shelf labels print (docs/ARCHITECTURE.md §32.8); null when it has none
   */
  record ProductInfo(long id, String productNo, String name, long unitOfMeasureId, BigDecimal unitAmount,
      long currencyId, String currencyCode, long productCategoryId, String taxCategoryCode, ProductType type,
      BigDecimal unitCost, boolean isEnabled, String primaryBarcode) {

    /** Whether the product has stock: only INVENTORY products do. */
    public boolean isInventory() {
      return type == ProductType.INVENTORY;
    }
  }
}
