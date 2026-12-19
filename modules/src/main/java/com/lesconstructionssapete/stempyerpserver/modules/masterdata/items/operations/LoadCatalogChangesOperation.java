package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository.UnitRow;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogChanges;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogProduct;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogUnit;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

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

  /** The changed products with the units each sells in (findUnits: a deleted product has none). */
  @Override
  public CatalogChanges execute(UnitOfWork uow, Input in) {
    List<CatalogProduct> products = items.changedProducts(uow, in.companyId(), in.productsAfter(),
        in.productsAfterId(), in.limit());
    Map<Long, List<CatalogUnit>> sellable = new HashMap<>();
    if (!products.isEmpty()) {
      for (UnitRow r : items.findUnits(uow, in.companyId(), products.stream().map(CatalogProduct::id).toList())) {
        if (r.isSellable()) {
          UnitConversion c = UnitConversion.of(r.unitQuantity(), r.stockQuantity());
          sellable.computeIfAbsent(r.productId(), id -> new ArrayList<>()).add(new CatalogUnit(r.unitOfMeasureId(),
              r.code(), r.decimals(), c.unitQuantity(), c.stockQuantity(), r.isEnabled()));
        }
      }
    }
    return new CatalogChanges(
        products.stream().map(p -> p.withUnits(sellable.getOrDefault(p.id(), List.of()))).toList(),
        items.changedBarcodes(uow, in.companyId(), in.barcodesAfter(), in.barcodesAfterId(), in.limit()));
  }
}
