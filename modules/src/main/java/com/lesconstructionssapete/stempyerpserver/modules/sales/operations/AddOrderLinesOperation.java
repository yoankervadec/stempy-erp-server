package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrder;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.AddedAmounts;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.PlacingLine;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Lines added to a sales order with their customer order's (§33.15 step
 * 9f2): written after its last, its totals raised, and the audit entry
 * LINES_ADDED on the order names them. The caller holds the order's lock.
 * Returns the lines' ids in the order given.
 */
public class AddOrderLinesOperation implements Operation<AddOrderLinesOperation.Input, List<Long>> {

  public static final String LINES_ADDED = "LINES_ADDED";

  public record Input(long companyId, long orderId, List<PlacingLine> lines, AddedAmounts amounts, Instant at,
      long userId, String requestId) {
  }

  private final SalesOrderRepository orders;
  private final AuditLog audit;

  public AddOrderLinesOperation(SalesOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public List<Long> execute(UnitOfWork uow, Input in) {
    List<Long> ids = orders.insertAdded(uow, new WriteContext(in.companyId(), in.userId(), in.at()), in.orderId(),
        in.lines(), in.amounts());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put("lines", new FieldChange(null, List.copyOf(ids)));
    changes.put(SalesOrder.TOTAL.name(), new FieldChange(null, in.amounts().total()));
    audit.record(uow, new AuditEntry(SalesOrder.DEF.name(), in.orderId(), in.companyId(), LINES_ADDED,
        in.userId(), in.requestId(), in.at(), changes));
    return ids;
  }
}
