package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.Completion;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosTransaction;
import com.lesconstructionssapete.stempyerpserver.modules.pos.TransactionStatus;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * An open cart the caller locked becomes COMPLETED with what completing
 * wrote (docs/ARCHITECTURE.md §33.4), moved to the finished
 * transactions with its lines, and audited COMPLETED on the transaction.
 */
public class CompleteCartOperation implements Operation<CompleteCartOperation.Input, Void> {

  public record Input(Completion completion, String requestId) {
  }

  private final PosCheckoutRepository checkout;
  private final AuditLog audit;

  public CompleteCartOperation(PosCheckoutRepository checkout, AuditLog audit) {
    this.checkout = checkout;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    Completion c = in.completion();
    if (checkout.complete(uow, c) != 1) {
      throw new IllegalStateException("Cart " + c.id() + " changed under its lock");
    }
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PosTransaction.STATUS.name(), new FieldChange(TransactionStatus.OPEN.name(),
        TransactionStatus.COMPLETED.name()));
    changes.put(PosTransaction.RECEIPT_NO.name(), new FieldChange(null, c.receiptNo()));
    changes.put(PosTransaction.INVOICE_ID.name(), new FieldChange(null, c.invoiceId() == null ? null
        : String.valueOf(c.invoiceId())));
    changes.put(PosTransaction.JOURNAL_ENTRY_ID.name(), new FieldChange(null,
        c.journalEntryId() == null ? null : String.valueOf(c.journalEntryId())));
    changes.put(PosTransaction.PAID_AMOUNT.name(), new FieldChange(null, c.paidAmount().toPlainString()));
    changes.put(PosTransaction.COMPLETED_BY_EMPLOYEE_ID.name(), new FieldChange(null,
        String.valueOf(c.employeeId())));
    if (c.depositAmount() != null) {
      changes.put(PosTransaction.DEPOSIT_AMOUNT.name(), new FieldChange(null, c.depositAmount().toPlainString()));
    }
    if (c.customerOrderId() != null) {
      changes.put(PosTransaction.CUSTOMER_ORDER_ID.name(), new FieldChange(null, String.valueOf(c.customerOrderId())));
    }
    audit.record(uow, new AuditEntry(PosTransaction.DEF.name(), c.id(), c.companyId(), "COMPLETED", c.userId(),
        in.requestId(), c.at(), changes));
    return null;
  }
}
