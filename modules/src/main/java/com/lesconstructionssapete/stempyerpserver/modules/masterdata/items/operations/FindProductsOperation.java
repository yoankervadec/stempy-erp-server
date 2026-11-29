package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The live products of the company among some ids, by id, as ItemsApi describes them. */
public class FindProductsOperation implements Operation<FindProductsOperation.Input, Map<Long, ProductInfo>> {

  public record Input(long companyId, Collection<Long> ids) {
    public Input {
      ids = List.copyOf(ids);
    }
  }

  private final ItemRepository items;

  public FindProductsOperation(ItemRepository items) {
    this.items = items;
  }

  @Override
  public Map<Long, ProductInfo> execute(UnitOfWork uow, Input in) {
    Map<Long, ProductInfo> out = new LinkedHashMap<>();
    items.findProducts(uow, in.companyId(), in.ids()).forEach(p -> out.put(p.id(), p));
    return out;
  }
}
