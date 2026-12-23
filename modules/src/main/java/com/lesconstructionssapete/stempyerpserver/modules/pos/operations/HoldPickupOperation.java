package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.PickupAmounts;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosTransaction;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What a pickup cart takes (§33.15 step 9e): the lines it held before go
 * back to their order, these are held by it, and the cart takes the order,
 * its customer and the amounts (its total what is left to pay once the
 * deposits apply). No order: the cart is a pickup no more. Audited PICKUP on
 * the cart with the order's number and the lines' numbers. The caller holds
 * the cart's and the order's locks.
 */
public class HoldPickupOperation implements Operation<HoldPickupOperation.Input, Void> {

  /** @param orderId null: no pickup any more ({@code lineIds} empty, {@code amounts} PickupAmounts.none()) */
  public record Input(long companyId, long transactionId, Long orderId, String orderNo, Long customerId,
      List<Long> lineIds, List<Long> lineNos, PickupAmounts amounts, Instant at, long userId, String requestId) {

    public Input {
      lineIds = List.copyOf(lineIds);
      lineNos = List.copyOf(lineNos);
    }
  }

  private final PosCustomerOrderRepository orders;
  private final AuditLog audit;

  public HoldPickupOperation(PosCustomerOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    orders.releaseLines(uow, in.companyId(), in.transactionId(), in.at(), in.userId());
    orders.holdLines(uow, in.companyId(), in.transactionId(), in.lineIds(), in.at(), in.userId());
    orders.setPickup(uow, in.companyId(), in.transactionId(), in.orderId(), in.customerId(), in.amounts(), in.at(),
        in.userId());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PosTransaction.PICKUP_ORDER_ID.name(), new FieldChange(null, in.orderNo()));
    changes.put("lineNos", new FieldChange(null, String.join(",", in.lineNos().stream().map(String::valueOf)
        .toList())));
    changes.put(PosTransaction.PICKUP_TOTAL.name(), new FieldChange(null, in.amounts().total().toPlainString()));
    changes.put(PosTransaction.DEPOSIT_APPLIED.name(), new FieldChange(null,
        in.amounts().depositApplied().toPlainString()));
    audit.record(uow, new AuditEntry(PosTransaction.DEF.name(), in.transactionId(), in.companyId(), "PICKUP",
        in.userId(), in.requestId(), in.at(), changes));
    return null;
  }
}
