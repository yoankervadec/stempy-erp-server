package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Public API of the items module, published in the ServiceRegistry: what a
 * document line (a sales invoice line, docs/ARCHITECTURE.md §28.3) starts
 * from, read in the caller's transaction. No permission is checked: the
 * calling module checked its own.
 */
public interface ItemsApi {

  /** The live products of the company among {@code ids}, by id; ids that aren't one are left out. */
  Map<Long, ProductInfo> products(UnitOfWork uow, long companyId, Collection<Long> ids);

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

  /** Whether something of the registering module points at the product, in the caller's transaction. */
  @FunctionalInterface
  interface UsageCheck {
    boolean isUsed(UnitOfWork uow, long companyId, long productId);
  }

  /**
   * @param unitAmount      the price, in {@code currencyId}, 4 decimals
   * @param taxCategoryCode STANDARD, ZERO_RATED, EXEMPT...
   * @param type            INVENTORY, NON_INVENTORY or SERVICE (docs/ARCHITECTURE.md §30.2)
   * @param unitCost        the fallback cost in the base currency, 6 decimals; null when none was set
   */
  record ProductInfo(long id, String productNo, String name, long unitOfMeasureId, BigDecimal unitAmount,
      long currencyId, long productCategoryId, String taxCategoryCode, String type, BigDecimal unitCost,
      boolean isEnabled) {

    /** Whether the product has stock: only INVENTORY products do. */
    public boolean isInventory() {
      return "INVENTORY".equals(type);
    }
  }
}
