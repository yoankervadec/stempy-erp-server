package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.ChangeAmounts;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosTransaction;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * What a change cart does (§33.15 step 9f1): the lines it held before go
 * back to their order, these are held by it to cancel, and the cart takes
 * the order, its customer, the reason and the amounts (its total the
 * deposits it refunds, below zero). No order: the cart is a change no more.
 * Audited ORDER_CHANGE on the cart with the order's number and the lines'
 * numbers. The caller holds the cart's and the order's locks.
 */
public class HoldChangeOperation implements Operation<HoldChangeOperation.Input, Void> {

  /** @param orderNo null when {@code change.orderId()} is null */
  public record Input(long companyId, long transactionId, String orderNo, List<Long> lineIds, List<Long> lineNos,
      ChangeAmounts change, Instant at, long userId, String requestId) {

    public Input {
      lineIds = List.copyOf(lineIds);
      lineNos = List.copyOf(lineNos);
    }
  }

  private final PosCustomerOrderRepository orders;
  private final AuditLog audit;

  public HoldChangeOperation(PosCustomerOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    orders.releaseLines(uow, in.companyId(), in.transactionId(), in.at(), in.userId());
    orders.holdChangeLines(uow, in.companyId(), in.transactionId(), in.lineIds(), in.at(), in.userId());
    orders.setChange(uow, in.companyId(), in.transactionId(), in.change(), in.at(), in.userId());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PosTransaction.CHANGE_ORDER_ID.name(), new FieldChange(null, in.orderNo()));
    changes.put("lineNos", new FieldChange(null, String.join(",", in.lineNos().stream().map(String::valueOf)
        .toList())));
    ChangeAmounts c = in.change();
    if (c.reasonCode() != null) {
      changes.put(PosTransaction.CHANGE_REASON_CODE.name(), new FieldChange(null, c.reasonCode()));
    }
    if (c.depositRefund() != null) {
      changes.put(PosTransaction.DEPOSIT_REFUND.name(), new FieldChange(null, c.depositRefund().toPlainString()));
    }
    if (c.transferAmount() != null) {
      changes.put(PosTransaction.TRANSFER_AMOUNT.name(), new FieldChange(null,
          c.transferAmount().toPlainString()));
    }
    audit.record(uow, new AuditEntry(PosTransaction.DEF.name(), in.transactionId(), in.companyId(), "ORDER_CHANGE",
        in.userId(), in.requestId(), in.at(), changes));
    return null;
  }
}
