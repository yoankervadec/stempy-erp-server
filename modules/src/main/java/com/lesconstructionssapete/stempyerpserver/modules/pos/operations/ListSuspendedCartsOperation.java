package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.SuspendedCart;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A store's suspended carts, oldest suspension first (docs/ARCHITECTURE.md §33.4). */
public class ListSuspendedCartsOperation implements Operation<ListSuspendedCartsOperation.Input, List<SuspendedCart>> {

  public record Input(long companyId, long storeId) {
  }

  private final PosCartRepository carts;

  public ListSuspendedCartsOperation(PosCartRepository carts) {
    this.carts = carts;
  }

  @Override
  public List<SuspendedCart> execute(UnitOfWork uow, Input in) {
    return carts.suspended(uow, in.companyId(), in.storeId());
  }
}
