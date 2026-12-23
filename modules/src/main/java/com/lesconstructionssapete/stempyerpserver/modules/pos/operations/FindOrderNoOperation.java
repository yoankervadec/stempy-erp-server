package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The live customer order of the company with this number (§33.15 step 9e): its id. */
public class FindOrderNoOperation implements Operation<FindOrderNoOperation.Input, Optional<Long>> {

  public record Input(long companyId, String orderNo) {
  }

  private final PosCustomerOrderRepository orders;

  public FindOrderNoOperation(PosCustomerOrderRepository orders) {
    this.orders = orders;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Input in) {
    return orders.idOf(uow, in.companyId(), in.orderNo());
  }
}
