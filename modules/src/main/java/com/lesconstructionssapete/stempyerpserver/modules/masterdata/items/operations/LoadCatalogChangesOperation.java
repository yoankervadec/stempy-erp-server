package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogChanges;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The register catalog's page (docs/ARCHITECTURE.md §33.17): products and
 * barcodes changed after their own positions, at most {@code limit} of each.
 */
public class LoadCatalogChangesOperation implements Operation<LoadCatalogChangesOperation.Input, CatalogChanges> {

  public record Input(long companyId, Instant productsAfter, long productsAfterId, Instant barcodesAfter,
      long barcodesAfterId, int limit) {
  }

  private final ItemRepository items;

  public LoadCatalogChangesOperation(ItemRepository items) {
    this.items = items;
  }

  @Override
  public CatalogChanges execute(UnitOfWork uow, Input in) {
    return new CatalogChanges(
        items.changedProducts(uow, in.companyId(), in.productsAfter(), in.productsAfterId(), in.limit()),
        items.changedBarcodes(uow, in.companyId(), in.barcodesAfter(), in.barcodesAfterId(), in.limit()));
  }
}
