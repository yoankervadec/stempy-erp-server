package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.NewPayment;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartLine;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Writes a payment taken for a cart, or sent to the card terminal (PENDING), the caller locked and checked
 * (docs/ARCHITECTURE.md §33.5), numbered after the cart's others, audited
 * CREATED on its line. Returns its id.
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
    changes.put(PosCartLine.TRANSACTION_ID.name(), new FieldChange(null, String.valueOf(p.transactionId())));
    changes.put(PosCartLine.TENDER_TYPE_ID.name(), new FieldChange(null, String.valueOf(p.tenderTypeId())));
    changes.put(PosCartLine.PAYMENT_AMOUNT.name(), new FieldChange(null, p.amount().toPlainString()));
    changes.put(PosCartLine.PAYMENT_STATUS.name(), new FieldChange(null, p.status().name()));
    audit.record(uow, new AuditEntry(PosCartLine.DEF.name(), id, p.companyId(), "CREATED", p.userId(),
        in.requestId(), p.at(), changes));
    return id;
  }
}
