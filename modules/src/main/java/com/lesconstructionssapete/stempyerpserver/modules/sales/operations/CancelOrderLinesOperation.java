package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrder;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * A sales order's lines cancelled with their customer order lines (§33.15
 * step 9f1): each marked cancelled, the order's version bumped, and the audit
 * entry LINES_CANCELLED on the order names the lines and the customer order's
 * reason. The caller holds the order's lock and checked the lines are open.
 */
public class CancelOrderLinesOperation implements Operation<CancelOrderLinesOperation.Input, Void> {

  public static final String LINES_CANCELLED = "LINES_CANCELLED";

  public record Input(long companyId, long orderId, List<Long> lineIds, String reason, Instant at, long userId,
      String requestId) {
  }

  private final SalesOrderRepository orders;
  private final AuditLog audit;

  public CancelOrderLinesOperation(SalesOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    orders.cancelLines(uow, in.companyId(), in.orderId(), in.lineIds(), in.at(), in.userId());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put("lines", new FieldChange(null, List.copyOf(in.lineIds())));
    if (in.reason() != null) {
      changes.put("reason", new FieldChange(null, in.reason()));
    }
    audit.record(uow, new AuditEntry(SalesOrder.DEF.name(), in.orderId(), in.companyId(), LINES_CANCELLED,
        in.userId(), in.requestId(), in.at(), changes));
    return null;
  }
}
