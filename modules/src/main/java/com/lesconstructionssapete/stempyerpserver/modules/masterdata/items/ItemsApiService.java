package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindByCodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.LoadCatalogChangesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindCategoryProductsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindProductUnitsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindProductsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.SetCurrentPriceOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Implements ItemsApi (orchestrator): runs in the caller's transaction. */
public class ItemsApiService implements ItemsApi {

  private final FindProductsOperation findProducts;
  private final FindCategoryProductsOperation findCategoryProducts;
  private final FindByCodeOperation findByCode;
  private final SetCurrentPriceOperation setCurrentPrice;
  private final ProductUsage usage;
  private final LoadCatalogChangesOperation loadCatalogChanges;
  private final FindProductUnitsOperation findUnits;

  ItemsApiService(FindProductsOperation findProducts, FindCategoryProductsOperation findCategoryProducts,
      FindByCodeOperation findByCode, SetCurrentPriceOperation setCurrentPrice, ProductUsage usage,
      LoadCatalogChangesOperation loadCatalogChanges, FindProductUnitsOperation findUnits) {
    this.findUnits = findUnits;
    this.loadCatalogChanges = loadCatalogChanges;
    this.findProducts = findProducts;
    this.findCategoryProducts = findCategoryProducts;
    this.findByCode = findByCode;
    this.setCurrentPrice = setCurrentPrice;
    this.usage = usage;
  }

  @Override
  public boolean setCurrentPrice(UnitOfWork uow, PriceUpdate update) {
    return setCurrentPrice.execute(uow, update);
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
  public Optional<CodeMatch> findByCode(UnitOfWork uow, long companyId, String code) {
    return findByCode.execute(uow, new FindByCodeOperation.Input(companyId, code));
  }

  @Override
  public List<Long> productIdsInCategory(UnitOfWork uow, long companyId, long categoryId, int limit) {
    return findCategoryProducts.execute(uow, new FindCategoryProductsOperation.Input(companyId, categoryId, limit));
  }

  @Override
  public CatalogChanges catalogChanges(UnitOfWork uow, long companyId, Instant productsAfter, long productsAfterId,
      Instant barcodesAfter, long barcodesAfterId, int limit) {
    return loadCatalogChanges.execute(uow, new LoadCatalogChangesOperation.Input(companyId, productsAfter,
        productsAfterId, barcodesAfter, barcodesAfterId, limit));
  }

  @Override
  public Map<Long, ProductUnits> units(UnitOfWork uow, long companyId, Collection<Long> productIds) {
    return findUnits.execute(uow, new FindProductUnitsOperation.Input(companyId, productIds));
  }

  @Override
  public Map<Long, ProductInfo> products(UnitOfWork uow, long companyId, Collection<Long> ids) {
    return findProducts.execute(uow, new FindProductsOperation.Input(companyId, ids));
  }
}
