package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindProductsOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Implements ItemsApi (orchestrator): runs in the caller's transaction. */
public class ItemsApiService implements ItemsApi {

  private final FindProductsOperation findProducts;

  public ItemsApiService(FindProductsOperation findProducts) {
    this.findProducts = findProducts;
  }

  @Override
  public Map<Long, ProductInfo> products(UnitOfWork uow, long companyId, Collection<Long> ids) {
    return findProducts.execute(uow, new FindProductsOperation.Input(companyId, ids));
  }
}
