package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A pickup cart voided (§33.15 step 9e): the lines it held go back to their order. */
public class ReleasePickupLinesOperation implements Operation<ReleasePickupLinesOperation.Input, Void> {

  public record Input(long companyId, long transactionId, Instant at, long userId) {
  }

  private final PosCustomerOrderRepository orders;

  public ReleasePickupLinesOperation(PosCustomerOrderRepository orders) {
    this.orders = orders;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    orders.releaseLines(uow, in.companyId(), in.transactionId(), in.at(), in.userId());
    return null;
  }
}
