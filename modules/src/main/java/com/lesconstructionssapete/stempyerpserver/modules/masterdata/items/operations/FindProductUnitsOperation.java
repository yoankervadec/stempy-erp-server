package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository.UnitRow;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductUnits;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.UnitInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

/**
 * The units of some live products, by product id (docs/ARCHITECTURE.md
 * §33.17): the stock unit (1 = 1, sellable and purchasable), then each live
 * row with its conversion.
 */
public class FindProductUnitsOperation implements Operation<FindProductUnitsOperation.Input, Map<Long, ProductUnits>> {

  public record Input(long companyId, Collection<Long> productIds) {
    public Input {
      productIds = List.copyOf(productIds);
    }
  }

  private final ItemRepository items;

  public FindProductUnitsOperation(ItemRepository items) {
    this.items = items;
  }

  @Override
  public Map<Long, ProductUnits> execute(UnitOfWork uow, Input in) {
    Map<Long, List<UnitRow>> byProduct = new LinkedHashMap<>();
    for (UnitRow r : items.findUnits(uow, in.companyId(), in.productIds())) {
      byProduct.computeIfAbsent(r.productId(), id -> new ArrayList<>()).add(r);
    }
    Map<Long, ProductUnits> out = new LinkedHashMap<>();
    byProduct.forEach((productId, rows) -> {
      UnitRow first = rows.get(0); // the stock unit: the query lists it first
      List<UnitInfo> units = new ArrayList<>();
      for (UnitRow r : rows) {
        units.add(new UnitInfo(r.unitOfMeasureId(), r.code(), r.decimals(),
            UnitConversion.of(r.unitQuantity(), r.stockQuantity()), r.isSellable(), r.isPurchasable(),
            r.isEnabled()));
      }
      out.put(productId, new ProductUnits(productId, first.stockUnitId(), first.salesUnitId(), first.priceUnitId(),
          units));
    });
    return out;
  }
}
