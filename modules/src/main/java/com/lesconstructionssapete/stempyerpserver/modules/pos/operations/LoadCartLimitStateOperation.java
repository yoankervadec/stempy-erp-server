package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.CartLimits.CartState;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A cart and its lines as the limits read them (docs/ARCHITECTURE.md §32.7,
 * §33.15 step 4f): before a save, to know what was saved, and after it.
 */
public class LoadCartLimitStateOperation implements Operation<LoadCartLimitStateOperation.Input,
    Optional<CartState>> {

  public record Input(long companyId, long transactionId) {
  }

  private final PosCartRepository carts;

  public LoadCartLimitStateOperation(PosCartRepository carts) {
    this.carts = carts;
  }

  @Override
  public Optional<CartState> execute(UnitOfWork uow, Input in) {
    return carts.limitState(uow, in.companyId(), in.transactionId());
  }
}
