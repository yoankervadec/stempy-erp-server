package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrder;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.PlacingLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.PlacingOrder;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * A sales order made by a customer order at the register (§33.15 step 9d1):
 * the order and its lines written as given, and its audit entry (CREATED,
 * naming its customer order). Returns the order's id, then its lines' ids.
 */
public class PlaceOrderOperation implements Operation<PlaceOrderOperation.Input, List<Long>> {

  public record Input(long companyId, PlacingOrder order, List<PlacingLine> lines, Instant at, long userId,
      String requestId) {
  }

  private final SalesOrderRepository orders;
  private final AuditLog audit;

  public PlaceOrderOperation(SalesOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public List<Long> execute(UnitOfWork uow, Input in) {
    List<Long> ids = orders.insertPlaced(uow, new WriteContext(in.companyId(), in.userId(), in.at()), in.order(),
        in.lines());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(SalesOrder.ORDER_NO.name(), new FieldChange(null, in.order().orderNo()));
    changes.put(SalesOrder.CUSTOMER_ORDER_NO.name(), new FieldChange(null, in.order().customerOrderNo()));
    changes.put(SalesOrder.TOTAL.name(), new FieldChange(null, in.order().total()));
    audit.record(uow, new AuditEntry(SalesOrder.DEF.name(), ids.get(0), in.companyId(), AuditEntry.CREATED,
        in.userId(), in.requestId(), in.at(), changes));
    return ids;
  }
}
