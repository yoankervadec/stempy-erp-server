package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.OrderDemand;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live sales order and its product lines, as its reservations need them (§30.5); empty when it is gone. */
public class LoadOrderDemandOperation implements Operation<LoadOrderDemandOperation.Input, Optional<OrderDemand>> {

  public record Input(long companyId, long orderId) {
  }

  private final SalesOrderRepository orders;

  public LoadOrderDemandOperation(SalesOrderRepository orders) {
    this.orders = orders;
  }

  @Override
  public Optional<OrderDemand> execute(UnitOfWork uow, Input input) {
    return orders.orderDemand(uow, input.companyId(), input.orderId());
  }
}
