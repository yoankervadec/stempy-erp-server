package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.UsageCheck;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The checks later modules registered (ItemsApi.addUsageCheck,
 * addStockCheck): whether something of theirs points at a product, so it
 * can't be deleted, and whether it has moved stock, so its type can't change.
 * Filled at startup, read on every delete, type change and product's _meta.
 */
final class ProductUsage {

  private final List<UsageCheck> usage = new CopyOnWriteArrayList<>();
  private final List<UsageCheck> stock = new CopyOnWriteArrayList<>();

  void addUsage(UsageCheck check) {
    usage.add(check);
  }

  void addStock(UsageCheck check) {
    stock.add(check);
  }

  boolean isUsed(UnitOfWork uow, long companyId, long productId) {
    return any(usage, uow, companyId, productId);
  }

  boolean hasStock(UnitOfWork uow, long companyId, long productId) {
    return any(stock, uow, companyId, productId);
  }

  private static boolean any(List<UsageCheck> checks, UnitOfWork uow, long companyId, long productId) {
    for (UsageCheck c : checks) {
      if (c.isUsed(uow, companyId, productId)) {
        return true;
      }
    }
    return false;
  }
}
