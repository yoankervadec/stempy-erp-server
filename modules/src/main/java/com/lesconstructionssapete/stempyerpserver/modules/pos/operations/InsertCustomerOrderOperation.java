package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrder;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.NewOrder;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * A customer order's header, written when its cart completes (§33.15 step
 * 9d1), audited CREATED; returns its id. Its lines follow once its sales
 * orders are placed (InsertCustomerOrderLinesOperation).
 */
public class InsertCustomerOrderOperation implements Operation<InsertCustomerOrderOperation.Input, Long> {

  public record Input(NewOrder order, String requestId) {
  }

  private final PosCustomerOrderRepository orders;
  private final AuditLog audit;

  public InsertCustomerOrderOperation(PosCustomerOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public Long execute(UnitOfWork uow, Input input) {
    NewOrder in = input.order();
    long id = orders.insertOrder(uow, in);
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PosCustomerOrder.ORDER_NO.name(), new FieldChange(null, in.orderNo()));
    changes.put(PosCustomerOrder.TRANSACTION_ID.name(), new FieldChange(null, String.valueOf(in.transactionId())));
    changes.put(PosCustomerOrder.TOTAL.name(), new FieldChange(null, in.total().toPlainString()));
    audit.record(uow, new AuditEntry(PosCustomerOrder.DEF.name(), id, in.companyId(), AuditEntry.CREATED,
        in.userId(), input.requestId(), in.at(), changes));
    return id;
  }
}
