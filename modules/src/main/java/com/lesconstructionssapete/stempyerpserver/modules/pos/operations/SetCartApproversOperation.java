package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosTransaction;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Who approved what a cart's lines and its discount ask above the cashier's
 * limits (docs/ARCHITECTURE.md §33.15 step 4f), written after the save that
 * asked: only what changed. When an approval was given, audited APPROVED on
 * the transaction: the approver and the fields they approved. The save's own
 * UPDATED entry shows the change itself.
 *
 * @see com.lesconstructionssapete.stempyerpserver.modules.pos.CartLimits
 */
public class SetCartApproversOperation implements Operation<SetCartApproversOperation.Input, Void> {

  /**
   * @param lines      line id to its new approver (null: none), for the lines whose approver changes
   * @param cart       whether the cart's discount's approver changes, to {@code cartApprover}
   * @param approverId the employee who approved in this request; null when nobody did
   * @param approved   the fields they approved ("lines[0].discountPercent")
   * @param pastPrices sale line id to its past price's new approver (null: none), for those that change
   */
  public record Input(long companyId, long transactionId, Map<Long, Long> lines, boolean cart, Long cartApprover,
      Long approverId, List<String> approved, Instant at, long userId, String requestId,
      Map<Long, Long> pastPrices) {
  }

  private final PosCartRepository carts;
  private final AuditLog audit;

  public SetCartApproversOperation(PosCartRepository carts, AuditLog audit) {
    this.carts = carts;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    in.lines().forEach((line, approver) -> carts.setLineApprover(uow, in.companyId(), line, approver));
    in.pastPrices().forEach((line, approver) -> carts.setPastPriceApprover(uow, in.companyId(), line, approver));
    if (in.cart()) {
      carts.setDiscountApprover(uow, in.companyId(), in.transactionId(), in.cartApprover());
    }
    if (in.approverId() != null) {
      Map<String, FieldChange> changes = new LinkedHashMap<>();
      changes.put("approvedByEmployeeId", new FieldChange(null, String.valueOf(in.approverId())));
      changes.put("approved", new FieldChange(null, String.join(", ", in.approved())));
      audit.record(uow, new AuditEntry(PosTransaction.DEF.name(), in.transactionId(), in.companyId(), "APPROVED",
          in.userId(), in.requestId(), in.at(), changes));
    }
    return null;
  }
}
