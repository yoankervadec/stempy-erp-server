package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.util.Collection;
import java.util.Map;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindProductsOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Implements ItemsApi (orchestrator): runs in the caller's transaction. */
public class ItemsApiService implements ItemsApi {

  private final FindProductsOperation findProducts;
  private final ProductUsage usage;

  ItemsApiService(FindProductsOperation findProducts, ProductUsage usage) {
    this.findProducts = findProducts;
    this.usage = usage;
  }

  @Override
  public void addUsageCheck(UsageCheck check) {
    usage.addUsage(Objects.requireNonNull(check, "check"));
  }

  @Override
  public void addStockCheck(UsageCheck check) {
    usage.addStock(Objects.requireNonNull(check, "check"));
  }

  @Override
  public Map<Long, ProductInfo> products(UnitOfWork uow, long companyId, Collection<Long> ids) {
    return findProducts.execute(uow, new FindProductsOperation.Input(companyId, ids));
  }
}
