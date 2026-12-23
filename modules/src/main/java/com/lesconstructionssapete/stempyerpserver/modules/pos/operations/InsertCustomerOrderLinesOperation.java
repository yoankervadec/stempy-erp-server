package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.time.Instant;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.NewLine;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A customer order's lines (§33.15 step 9d1), each with its sales order line; their ids. Audited with the order. */
public class InsertCustomerOrderLinesOperation
    implements Operation<InsertCustomerOrderLinesOperation.Input, List<Long>> {

  public record Input(long companyId, long orderId, List<NewLine> lines, Instant at, long userId) {
  }

  private final PosCustomerOrderRepository orders;

  public InsertCustomerOrderLinesOperation(PosCustomerOrderRepository orders) {
    this.orders = orders;
  }

  @Override
  public List<Long> execute(UnitOfWork uow, Input in) {
    return orders.insertLines(uow, in.companyId(), in.orderId(), in.lines(), in.at(), in.userId());
  }
}
