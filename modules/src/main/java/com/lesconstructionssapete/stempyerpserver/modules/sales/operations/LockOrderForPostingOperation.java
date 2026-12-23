package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.OrderForPosting;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live sales order and its lines, locked for posting (§33.15 step 9b2); empty when it is gone. */
public class LockOrderForPostingOperation
    implements Operation<LockOrderForPostingOperation.Input, Optional<OrderForPosting>> {

  public record Input(long companyId, long orderId) {
  }

  private final SalesOrderRepository orders;

  public LockOrderForPostingOperation(SalesOrderRepository orders) {
    this.orders = orders;
  }

  @Override
  public Optional<OrderForPosting> execute(UnitOfWork uow, Input input) {
    return orders.lockForPosting(uow, input.companyId(), input.orderId());
  }
}
