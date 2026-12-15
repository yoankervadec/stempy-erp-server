package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.InvoiceStatus;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PostedSalesInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * A posted credit note's total added to the invoice it credits; the invoice
 * CANCELLED once credited in full. Audited CREDITED on the invoice, naming
 * the credit note. The caller holds the invoice's lock and checked the limit.
 */
public class ApplyCreditOperation implements Operation<ApplyCreditOperation.Input, Void> {

  public static final String CREDITED = "CREDITED";

  public record Input(long companyId, long invoiceId, BigDecimal creditedBefore, BigDecimal invoiceTotal,
      BigDecimal credit, String creditNoteNo, Instant at, long userId, String requestId) {
  }

  private final SalesRepository sales;
  private final AuditLog audit;

  public ApplyCreditOperation(SalesRepository sales, AuditLog audit) {
    this.sales = sales;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    BigDecimal after = in.creditedBefore().add(in.credit());
    boolean cancel = after.compareTo(in.invoiceTotal()) == 0;
    sales.applyCredit(uow, in.invoiceId(), after, cancel, in.at(), in.userId());

    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PostedSalesInvoice.CREDITED_TOTAL.name(), new FieldChange(in.creditedBefore().toPlainString(),
        after.toPlainString()));
    if (cancel) {
      changes.put(PostedSalesInvoice.STATUS.name(), new FieldChange(InvoiceStatus.POSTED.name(),
          InvoiceStatus.CANCELLED.name()));
    }
    changes.put("creditNoteNo", new FieldChange(null, in.creditNoteNo()));
    audit.record(uow, new AuditEntry(PostedSalesInvoice.DEF.name(), in.invoiceId(), in.companyId(), CREDITED,
        in.userId(), in.requestId(), in.at(), changes));
    return null;
  }
}
