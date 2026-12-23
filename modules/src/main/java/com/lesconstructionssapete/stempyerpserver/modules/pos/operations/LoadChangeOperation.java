package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.ChangeAmounts;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A change cart as its route set it (§33.15 step 9f1), and the completed
 * carts that took the order's deposits (what a refund of them goes back to);
 * empty for a cart that isn't a change.
 */
public class LoadChangeOperation implements Operation<LoadChangeOperation.Input,
    Optional<LoadChangeOperation.Output>> {

  public record Input(long companyId, long transactionId) {
  }

  /** @param depositCarts the order's own cart and those paying on it, that took a deposit */
  public record Output(ChangeAmounts change, List<Long> depositCarts) {
  }

  private final PosCustomerOrderRepository orders;

  public LoadChangeOperation(PosCustomerOrderRepository orders) {
    this.orders = orders;
  }

  @Override
  public Optional<Output> execute(UnitOfWork uow, Input in) {
    return orders.change(uow, in.companyId(), in.transactionId()).map(c -> new Output(c,
        orders.depositTransactions(uow, in.companyId(), c.orderId())));
  }
}
