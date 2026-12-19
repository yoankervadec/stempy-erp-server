package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PaymentRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesPayment;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesPaymentStatus;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Completes a payment's posting (docs/ARCHITECTURE.md §33.15 step 7): the
 * journal entry and the ledger entry it wrote, and the audit entry POSTED.
 */
public class MarkPaymentPostedOperation implements Operation<MarkPaymentPostedOperation.Input, Void> {

  public static final String POSTED = "POSTED";

  public record Input(long companyId, long paymentId, String paymentNo, BigDecimal amount, long journalEntryId,
      long ledgerEntryId, long userId, String requestId, Instant at) {
  }

  private final PaymentRepository payments;
  private final AuditLog audit;

  public MarkPaymentPostedOperation(PaymentRepository payments, AuditLog audit) {
    this.payments = payments;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    payments.setPosting(uow, in.companyId(), in.paymentId(), in.journalEntryId(), in.ledgerEntryId());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(SalesPayment.PAYMENT_NO.name(), new FieldChange(null, in.paymentNo()));
    changes.put(SalesPayment.STATUS.name(), new FieldChange(null, SalesPaymentStatus.POSTED.name()));
    changes.put(SalesPayment.AMOUNT.name(), new FieldChange(null, in.amount().toPlainString()));
    changes.put(SalesPayment.JOURNAL_ENTRY_ID.name(), new FieldChange(null, in.journalEntryId()));
    audit.record(uow, new AuditEntry(SalesPayment.DEF.name(), in.paymentId(), in.companyId(), POSTED, in.userId(),
        in.requestId(), in.at(), changes));
    return null;
  }
}
