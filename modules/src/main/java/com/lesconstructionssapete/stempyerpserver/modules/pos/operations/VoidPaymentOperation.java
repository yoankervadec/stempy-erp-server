package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PaymentStatus;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosPayment;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/** An approved payment of a cart the caller locked, VOIDED, audited VOIDED on the payment. */
public class VoidPaymentOperation implements Operation<VoidPaymentOperation.Input, Void> {

  public record Input(long companyId, long paymentId, long employeeId, Instant at, long userId, String requestId) {
  }

  private final PosCheckoutRepository checkout;
  private final AuditLog audit;

  public VoidPaymentOperation(PosCheckoutRepository checkout, AuditLog audit) {
    this.checkout = checkout;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    if (checkout.voidPayment(uow, in.companyId(), in.paymentId(), in.at(), in.employeeId(), in.userId()) != 1) {
      throw new IllegalStateException("Payment " + in.paymentId() + " changed under its cart's lock");
    }
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PosPayment.STATUS.name(), new FieldChange(PaymentStatus.APPROVED.name(),
        PaymentStatus.VOIDED.name()));
    changes.put(PosPayment.VOIDED_BY_EMPLOYEE_ID.name(), new FieldChange(null, String.valueOf(in.employeeId())));
    audit.record(uow, new AuditEntry(PosPayment.DEF.name(), in.paymentId(), in.companyId(), "VOIDED", in.userId(),
        in.requestId(), in.at(), changes));
    return null;
  }
}
