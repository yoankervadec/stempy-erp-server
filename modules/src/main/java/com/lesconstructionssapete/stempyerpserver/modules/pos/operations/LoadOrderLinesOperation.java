package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.OrderLineToFulfil;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A customer order's lines as fulfilling sees them (§33.15 step 9e): the
 * order's ({@code orderId}), or those a pickup cart holds or took
 * ({@code transactionId}), or a change cart holds or cancelled
 * ({@code change}), by line number.
 */
public class LoadOrderLinesOperation implements Operation<LoadOrderLinesOperation.Input, List<OrderLineToFulfil>> {

  /** Exactly one of {@code orderId} and {@code transactionId}. */
  public record Input(long companyId, Long orderId, Long transactionId, boolean change) {

    public static Input ofOrder(long companyId, long orderId) {
      return new Input(companyId, orderId, null, false);
    }

    public static Input ofCart(long companyId, long transactionId) {
      return new Input(companyId, null, transactionId, false);
    }

    public static Input ofChange(long companyId, long transactionId) {
      return new Input(companyId, null, transactionId, true);
    }
  }

  private final PosCustomerOrderRepository orders;

  public LoadOrderLinesOperation(PosCustomerOrderRepository orders) {
    this.orders = orders;
  }

  @Override
  public List<OrderLineToFulfil> execute(UnitOfWork uow, Input in) {
    return in.orderId() != null ? orders.orderLines(uow, in.companyId(), in.orderId())
        : in.change() ? orders.changeLines(uow, in.companyId(), in.transactionId())
        : orders.pickupLines(uow, in.companyId(), in.transactionId());
  }
}
