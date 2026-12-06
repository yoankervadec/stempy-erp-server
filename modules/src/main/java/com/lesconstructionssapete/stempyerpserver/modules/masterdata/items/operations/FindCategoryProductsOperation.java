package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The ids of a category's enabled live products, by product number, at most a limit. */
public class FindCategoryProductsOperation implements Operation<FindCategoryProductsOperation.Input, List<Long>> {

  public record Input(long companyId, long categoryId, int limit) {
  }

  private final ItemRepository items;

  public FindCategoryProductsOperation(ItemRepository items) {
    this.items = items;
  }

  @Override
  public List<Long> execute(UnitOfWork uow, Input in) {
    return items.findCategoryProductIds(uow, in.companyId(), in.categoryId(), in.limit());
  }
}
