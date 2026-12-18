package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.PostVoidMark;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosTransaction;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * A new cart made the post-void of a receipt (docs/ARCHITECTURE.md §33.10):
 * the receipt, the reason, who approved it; audited POST_VOID on the cart,
 * with the receipt's number.
 */
public class MarkPostVoidOperation implements Operation<MarkPostVoidOperation.Input, Void> {

  public record Input(PostVoidMark mark, String requestId) {
  }

  private final PosReturnRepository returns;
  private final AuditLog audit;

  public MarkPostVoidOperation(PosReturnRepository returns, AuditLog audit) {
    this.returns = returns;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    PostVoidMark m = in.mark();
    returns.markPostVoid(uow, m);
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PosTransaction.POST_VOID_OF_ID.name(), new FieldChange(null, String.valueOf(m.originalId())));
    changes.put("receiptNo", new FieldChange(null, m.receiptNo()));
    changes.put(PosTransaction.POST_VOID_REASON_CODE.name(), new FieldChange(null, m.reasonCode()));
    if (m.approvedByEmployeeId() != null) {
      changes.put(PosTransaction.POST_VOID_APPROVED_BY_EMPLOYEE_ID.name(), new FieldChange(null,
          String.valueOf(m.approvedByEmployeeId())));
    }
    audit.record(uow, new AuditEntry(PosTransaction.DEF.name(), m.transactionId(), m.companyId(), "POST_VOID",
        m.userId(), in.requestId(), m.at(), changes));
    return null;
  }
}
