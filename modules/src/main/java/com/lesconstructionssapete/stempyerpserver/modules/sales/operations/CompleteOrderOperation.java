package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PostedSalesOrder;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderStatus;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * A sales order done (§33.15 step 9b3, §35.9): moved to the posted tables as
 * POSTED (every line posted) or CLOSED (with lines left), its active rows
 * deleted, and the audit entry of that status on the posted order. The
 * caller holds the order's lock.
 */
public class CompleteOrderOperation implements Operation<CompleteOrderOperation.Input, Void> {

  /** @param closeReason a closed order's reason, or null */
  public record Input(long companyId, long orderId, SalesOrderStatus status, String closeReason, Instant at,
      long userId, String requestId) {
  }

  private final SalesOrderRepository orders;
  private final AuditLog audit;

  public CompleteOrderOperation(SalesOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    if (in.status() == SalesOrderStatus.OPEN) {
      throw new IllegalArgumentException("An order done is POSTED or CLOSED");
    }
    if (!orders.moveToPosted(uow, in.companyId(), in.orderId(), in.status().name(), in.closeReason(), in.at(),
        in.userId())) {
      throw new IllegalStateException("Sales order " + in.orderId() + " changed under its lock");
    }
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PostedSalesOrder.STATUS.name(), new FieldChange(SalesOrderStatus.OPEN.name(), in.status().name()));
    if (in.closeReason() != null) {
      changes.put(PostedSalesOrder.CLOSE_REASON.name(), new FieldChange(null, in.closeReason()));
    }
    audit.record(uow, new AuditEntry(PostedSalesOrder.DEF.name(), in.orderId(), in.companyId(), in.status().name(),
        in.userId(), in.requestId(), in.at(), changes));
    return null;
  }
}
