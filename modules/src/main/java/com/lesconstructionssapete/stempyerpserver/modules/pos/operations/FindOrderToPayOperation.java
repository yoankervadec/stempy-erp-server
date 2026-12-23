package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.OrderToPay;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A customer order as a deposit on it needs it (§33.15 step 9d2), locked when asked; empty when gone. */
public class FindOrderToPayOperation implements Operation<FindOrderToPayOperation.Input, Optional<OrderToPay>> {

  public record Input(long companyId, long orderId, boolean lock) {
  }

  private final PosCustomerOrderRepository orders;

  public FindOrderToPayOperation(PosCustomerOrderRepository orders) {
    this.orders = orders;
  }

  @Override
  public Optional<OrderToPay> execute(UnitOfWork uow, Input in) {
    return orders.orderToPay(uow, in.companyId(), in.orderId(), in.lock());
  }
}
