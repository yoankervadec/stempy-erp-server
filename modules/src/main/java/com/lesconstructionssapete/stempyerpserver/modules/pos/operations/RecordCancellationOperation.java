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
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * A change cart completed on its customer order (§33.15 steps 9f1, 9f2): its
 * lines cancelled on the day for the reason (those it replaced without one), the order adds what they came to and
 * what its deposits gave back, and takes its status from its lines. Audited
 * on the order: CANCELLED when nothing is left of it, else CHANGED, with the
 * lines, the reason, the amounts and the receipt. The caller holds the
 * order's lock and checked the lines are open. Returns the new status.
 */
public class RecordCancellationOperation implements Operation<RecordCancellationOperation.Input,
    CustomerOrderStatus> {

  /**
   * @param returned what left the deposits: refunded, or transferred (zero: nothing)
   * @param transferOrderNo the order the deposits went to; null: refunded, or nothing
   * @param approvedBy who approved the change, when the cashier couldn't; null otherwise
   */
  public record Input(long companyId, long orderId, CustomerOrderStatus before, List<Long> lineIds,
      List<Long> replacedIds, List<Long> lineNos, String reasonCode, BigDecimal cancelled, BigDecimal returned, String transferOrderNo,
      LocalDate date, long transactionId, String receiptNo, Long approvedBy, Instant at, long userId,
      String requestId) {

    public Input {
      lineIds = List.copyOf(lineIds);
      replacedIds = List.copyOf(replacedIds);
      lineNos = List.copyOf(lineNos);
    }
  }

  private final PosCustomerOrderRepository orders;
  private final AuditLog audit;

  public RecordCancellationOperation(PosCustomerOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public CustomerOrderStatus execute(UnitOfWork uow, Input in) {
    List<Long> plain = in.lineIds().stream().filter(l -> !in.replacedIds().contains(l)).toList();
    int n = orders.cancelLines(uow, in.companyId(), in.orderId(), plain, in.date(), in.reasonCode(),
        in.transactionId(), in.at(), in.userId());
    n += orders.cancelLines(uow, in.companyId(), in.orderId(), in.replacedIds(), in.date(), null,
        in.transactionId(), in.at(), in.userId());
    if (n != in.lineIds().size()) {
      throw new IllegalStateException("Customer order " + in.orderId() + "'s lines changed under its lock");
    }
    if (in.approvedBy() != null) {
      orders.approveChange(uow, in.companyId(), in.transactionId(), in.approvedBy());
    }
    CustomerOrderStatus status = orders.statusFromLines(uow, in.companyId(), in.orderId());
    orders.afterChange(uow, in.companyId(), in.orderId(), in.cancelled(), in.returned(), status, in.at(),
        in.userId());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    if (status != in.before()) {
      changes.put(PosCustomerOrder.STATUS.name(), new FieldChange(in.before().name(), status.name()));
    }
    if (!in.lineNos().isEmpty()) {
      changes.put("cancelledLineNos", new FieldChange(null, String.join(",", in.lineNos().stream()
          .map(String::valueOf).toList())));
      if (in.reasonCode() != null) {
        changes.put("reasonCode", new FieldChange(null, in.reasonCode()));
      }
      changes.put(PosCustomerOrder.CANCELLED_TOTAL.name(), new FieldChange(null, in.cancelled().toPlainString()));
    }
    if (in.returned().signum() != 0) {
      changes.put(in.transferOrderNo() == null ? "depositRefunded" : "depositTransferred",
          new FieldChange(null, in.returned().toPlainString()));
      if (in.transferOrderNo() != null) {
        changes.put("transferOrderNo", new FieldChange(null, in.transferOrderNo()));
      }
    }
    changes.put("receiptNo", new FieldChange(null, in.receiptNo()));
    audit.record(uow, new AuditEntry(PosCustomerOrder.DEF.name(), in.orderId(), in.companyId(),
        status == CustomerOrderStatus.CANCELLED ? "CANCELLED" : "CHANGED", in.userId(), in.requestId(), in.at(),
        changes));
    return status;
  }
}
