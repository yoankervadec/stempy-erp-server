package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.CartStore;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The store a cart is calculated for: its site gives the place of supply and the location. */
public class FindCartStoreOperation implements Operation<FindCartStoreOperation.Input, Optional<CartStore>> {

  public record Input(long companyId, long storeId) {
  }

  private final PosCartRepository carts;

  public FindCartStoreOperation(PosCartRepository carts) {
    this.carts = carts;
  }

  @Override
  public Optional<CartStore> execute(UnitOfWork uow, Input in) {
    return carts.store(uow, in.companyId(), in.storeId());
  }
}
