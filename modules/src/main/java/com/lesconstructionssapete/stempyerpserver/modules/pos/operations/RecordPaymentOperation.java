package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PaymentStatus;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.NewPayment;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosPayment;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Writes a payment taken for a cart the caller locked and checked
 * (docs/ARCHITECTURE.md §33.5), numbered after the cart's others, audited
 * CREATED on the payment. Returns its id.
 */
public class RecordPaymentOperation implements Operation<RecordPaymentOperation.Input, Long> {

  public record Input(NewPayment payment, String requestId) {
  }

  private final PosCheckoutRepository checkout;
  private final AuditLog audit;

  public RecordPaymentOperation(PosCheckoutRepository checkout, AuditLog audit) {
    this.checkout = checkout;
    this.audit = audit;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    NewPayment p = in.payment();
    long id = checkout.insertPayment(uow, p);
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PosPayment.TRANSACTION_ID.name(), new FieldChange(null, String.valueOf(p.transactionId())));
    changes.put(PosPayment.TENDER_TYPE_ID.name(), new FieldChange(null, String.valueOf(p.tenderTypeId())));
    changes.put(PosPayment.AMOUNT.name(), new FieldChange(null, p.amount().toPlainString()));
    changes.put(PosPayment.STATUS.name(), new FieldChange(null, PaymentStatus.APPROVED.name()));
    audit.record(uow, new AuditEntry(PosPayment.DEF.name(), id, p.companyId(), "CREATED", p.userId(),
        in.requestId(), p.at(), changes));
    return id;
  }
}
