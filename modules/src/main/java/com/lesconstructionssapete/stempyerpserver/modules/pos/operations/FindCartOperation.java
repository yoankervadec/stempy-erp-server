package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.StoredCart;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A cart (docs/ARCHITECTURE.md §33.4): by its id, or the register's open
 * one (id null, registerId given); lock: FOR UPDATE.
 */
public class FindCartOperation implements Operation<FindCartOperation.Input, Optional<StoredCart>> {

  public record Input(long companyId, Long id, Long registerId, boolean lock) {

    public static Input byId(long companyId, long id, boolean lock) {
      return new Input(companyId, id, null, lock);
    }

    public static Input openOn(long companyId, long registerId, boolean lock) {
      return new Input(companyId, null, registerId, lock);
    }
  }

  private final PosCartRepository carts;

  public FindCartOperation(PosCartRepository carts) {
    this.carts = carts;
  }

  @Override
  public Optional<StoredCart> execute(UnitOfWork uow, Input in) {
    return in.id() != null ? carts.cart(uow, in.companyId(), in.id(), in.lock())
        : carts.openCart(uow, in.companyId(), in.registerId(), in.lock());
  }
}
