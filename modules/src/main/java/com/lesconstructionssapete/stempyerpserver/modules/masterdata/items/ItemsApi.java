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
   * @param unitAmount      the price, in {@code currencyId}, 4 decimals
   * @param taxCategoryCode STANDARD, ZERO_RATED, EXEMPT...
   * @param type            INVENTORY, NON_INVENTORY or SERVICE (docs/ARCHITECTURE.md §30.2)
   */
  record ProductInfo(long id, String productNo, String name, long unitOfMeasureId, BigDecimal unitAmount,
      long currencyId, long productCategoryId, String taxCategoryCode, String type, boolean isEnabled) {

    /** Whether the product has stock: only INVENTORY products do. */
    public boolean isInventory() {
      return "INVENTORY".equals(type);
    }
  }
}
