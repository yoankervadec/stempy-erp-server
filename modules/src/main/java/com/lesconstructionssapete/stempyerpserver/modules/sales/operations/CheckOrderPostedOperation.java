package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether a line of the sales order has posted (§33.15 step 9b2): such an order no longer changes. */
public class CheckOrderPostedOperation implements Operation<CheckOrderPostedOperation.Input, Boolean> {

  public record Input(long companyId, long orderId) {
  }

  private final SalesOrderRepository orders;

  public CheckOrderPostedOperation(SalesOrderRepository orders) {
    this.orders = orders;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input input) {
    return orders.hasPostedLines(uow, input.companyId(), input.orderId());
  }
}
