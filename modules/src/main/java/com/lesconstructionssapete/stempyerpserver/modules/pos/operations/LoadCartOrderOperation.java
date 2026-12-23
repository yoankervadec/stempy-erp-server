package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.CartOrder;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** An order cart's own fields, as its completion reads them (§33.15 step 9d1); empty when it is gone. */
public class LoadCartOrderOperation implements Operation<LoadCartOrderOperation.Input, Optional<CartOrder>> {

  public record Input(long companyId, long transactionId) {
  }

  private final PosCustomerOrderRepository orders;

  public LoadCartOrderOperation(PosCustomerOrderRepository orders) {
    this.orders = orders;
  }

  @Override
  public Optional<CartOrder> execute(UnitOfWork uow, Input in) {
    return orders.cartOrder(uow, in.companyId(), in.transactionId());
  }
}
