package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrder;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * A deposit taken on a customer order (§33.15 step 9d2): added to its total
 * of deposits, audited DEPOSIT on the order with the receipt that took it.
 * The caller holds the order's lock.
 */
public class AddDepositOperation implements Operation<AddDepositOperation.Input, Void> {

  /** @param before the order's deposits before this one */
  public record Input(long companyId, long orderId, BigDecimal before, BigDecimal amount, String receiptNo,
      Instant at, long userId, String requestId) {
  }

  private final PosCustomerOrderRepository orders;
  private final AuditLog audit;

  public AddDepositOperation(PosCustomerOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    orders.addDeposit(uow, in.companyId(), in.orderId(), in.amount(), in.at(), in.userId());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PosCustomerOrder.DEPOSIT_TOTAL.name(), new FieldChange(in.before().toPlainString(),
        in.before().add(in.amount()).toPlainString()));
    changes.put("receiptNo", new FieldChange(null, in.receiptNo()));
    audit.record(uow, new AuditEntry(PosCustomerOrder.DEF.name(), in.orderId(), in.companyId(), "DEPOSIT",
        in.userId(), in.requestId(), in.at(), changes));
    return null;
  }
}
