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
 * A sales order's lines posted (§33.15 step 9b2): each line names the posted
 * invoice line it went out on, the order's version is bumped, and the audit
 * entry POSTED on the order names the invoice and the lines. The caller holds
 * the order's lock.
 */
public class MarkOrderLinesPostedOperation implements Operation<MarkOrderLinesPostedOperation.Input, Void> {

  public static final String POSTED = "POSTED";

  /** @param invoiceLines order line id -> posted invoice line id, in the order's line order */
  public record Input(long companyId, long orderId, long invoiceId, String invoiceNo, Map<Long, Long> invoiceLines,
      Instant at, long userId, String requestId) {
  }

  private final SalesOrderRepository orders;
  private final AuditLog audit;

  public MarkOrderLinesPostedOperation(SalesOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    orders.markPosted(uow, in.companyId(), in.orderId(), in.invoiceId(), in.invoiceLines(), in.at(), in.userId());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put("invoiceNo", new FieldChange(null, in.invoiceNo()));
    changes.put("lines", new FieldChange(null, List.copyOf(in.invoiceLines().keySet())));
    audit.record(uow, new AuditEntry(SalesOrder.DEF.name(), in.orderId(), in.companyId(), POSTED, in.userId(),
        in.requestId(), in.at(), changes));
    return null;
  }
}
