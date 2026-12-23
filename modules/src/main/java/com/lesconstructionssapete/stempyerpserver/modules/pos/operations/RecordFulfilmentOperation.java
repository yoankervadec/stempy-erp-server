package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.CustomerOrderStatus;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrder;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Lines of a customer order posted (§33.15 step 9e: picked up at the till or
 * delivered from the back office): each line carried by a sales order line
 * posted names its invoice and the day; the order adds the deposits applied
 * and takes its status from its lines. Audited FULFILLED on the order with
 * the invoices, the deposits applied, the receipt (a pickup's) and the
 * status. The caller holds the order's lock. Returns the new status.
 */
public class RecordFulfilmentOperation implements Operation<RecordFulfilmentOperation.Input, CustomerOrderStatus> {

  /** The sales order lines one invoice posted. */
  public record Invoiced(long invoiceId, String invoiceNo, List<Long> salesOrderLineIds) {

    public Invoiced {
      salesOrderLineIds = List.copyOf(salesOrderLineIds);
    }
  }

  /**
   * @param pickupTransactionId the pickup cart; null: a delivery posted in the back office
   * @param receiptNo           the pickup's receipt; null for a delivery
   */
  public record Input(long companyId, long orderId, CustomerOrderStatus before, BigDecimal depositAppliedBefore,
      List<Invoiced> invoices, LocalDate date, BigDecimal depositApplied, Long pickupTransactionId,
      String receiptNo, Instant at, long userId, String requestId) {

    public Input {
      invoices = List.copyOf(invoices);
    }
  }

  private final PosCustomerOrderRepository orders;
  private final AuditLog audit;

  public RecordFulfilmentOperation(PosCustomerOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public CustomerOrderStatus execute(UnitOfWork uow, Input in) {
    for (Invoiced i : in.invoices()) {
      orders.fulfil(uow, in.companyId(), in.orderId(), i.salesOrderLineIds(), i.invoiceId(), i.invoiceNo(),
          in.date(), in.pickupTransactionId(), in.at(), in.userId());
    }
    CustomerOrderStatus status = orders.afterFulfilment(uow, in.companyId(), in.orderId(), in.depositApplied(),
        in.at(), in.userId());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    if (status != in.before()) {
      changes.put(PosCustomerOrder.STATUS.name(), new FieldChange(in.before().name(), status.name()));
    }
    if (in.depositApplied().signum() != 0) {
      changes.put(PosCustomerOrder.DEPOSIT_APPLIED.name(), new FieldChange(
          in.depositAppliedBefore().toPlainString(), in.depositAppliedBefore().add(in.depositApplied())
              .toPlainString()));
    }
    changes.put("invoiceNos", new FieldChange(null, String.join(",", in.invoices().stream()
        .map(Invoiced::invoiceNo).toList())));
    if (in.receiptNo() != null) {
      changes.put("receiptNo", new FieldChange(null, in.receiptNo()));
    }
    audit.record(uow, new AuditEntry(PosCustomerOrder.DEF.name(), in.orderId(), in.companyId(), "FULFILLED",
        in.userId(), in.requestId(), in.at(), changes));
    return status;
  }
}
