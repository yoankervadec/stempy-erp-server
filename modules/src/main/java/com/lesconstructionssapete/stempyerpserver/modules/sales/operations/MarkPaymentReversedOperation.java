package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.Instant;
import java.time.LocalDate;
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
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Marks a payment REVERSED (docs/ARCHITECTURE.md §33.15 step 7), with the
 * date, the reason and the mirror entry, and audits REVERSED. The caller
 * holds the payment's lock.
 */
public class MarkPaymentReversedOperation implements Operation<MarkPaymentReversedOperation.Input, Void> {

  public static final String REVERSED = "REVERSED";

  public record Input(long companyId, long paymentId, LocalDate date, String reason, long reversalJournalEntryId,
      long userId, String requestId, Instant at) {
  }

  private final PaymentRepository payments;
  private final AuditLog audit;

  public MarkPaymentReversedOperation(PaymentRepository payments, AuditLog audit) {
    this.payments = payments;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    payments.markReversed(uow, new WriteContext(in.companyId(), in.userId(), in.at()), in.paymentId(), in.date(),
        in.reason(), in.reversalJournalEntryId());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(SalesPayment.STATUS.name(), new FieldChange(SalesPaymentStatus.POSTED.name(),
        SalesPaymentStatus.REVERSED.name()));
    changes.put(SalesPayment.REVERSAL_DATE.name(), new FieldChange(null, in.date().toString()));
    if (in.reason() != null) {
      changes.put(SalesPayment.REVERSAL_REASON.name(), new FieldChange(null, in.reason()));
    }
    changes.put(SalesPayment.REVERSAL_JOURNAL_ENTRY_ID.name(), new FieldChange(null, in.reversalJournalEntryId()));
    audit.record(uow, new AuditEntry(SalesPayment.DEF.name(), in.paymentId(), in.companyId(), REVERSED, in.userId(),
        in.requestId(), in.at(), changes));
    return null;
  }
}
