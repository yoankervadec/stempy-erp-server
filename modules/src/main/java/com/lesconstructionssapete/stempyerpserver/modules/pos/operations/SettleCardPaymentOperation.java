package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.pos.PaymentStatus;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartLine;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * A PENDING card payment of a cart the caller locked, settled: APPROVED with
 * the terminal's code and card, or DECLINED, CANCELLED, TIMED_OUT. Audited
 * under that status on its line.
 */
public class SettleCardPaymentOperation implements Operation<SettleCardPaymentOperation.Input, Void> {

  /** @param message why the terminal didn't take it; null when it did, or when cancelled at the till */
  public record Input(long companyId, long paymentId, PaymentStatus status, String reference, String cardLast4,
      String message, Instant at, long userId, String requestId) {
  }

  private final PosCheckoutRepository checkout;
  private final AuditLog audit;

  public SettleCardPaymentOperation(PosCheckoutRepository checkout, AuditLog audit) {
    this.checkout = checkout;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    if (checkout.settleCard(uow, in.companyId(), in.paymentId(), in.status(), in.reference(), in.cardLast4(),
        in.message(), in.at(), in.userId()) != 1) {
      throw new IllegalStateException("Payment " + in.paymentId() + " changed under its cart's lock");
    }
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PosCartLine.PAYMENT_STATUS.name(), new FieldChange(PaymentStatus.PENDING.name(), in.status().name()));
    if (in.message() != null) {
      changes.put(PosCartLine.TERMINAL_MESSAGE.name(), new FieldChange(null, in.message()));
    }
    audit.record(uow, new AuditEntry(PosCartLine.DEF.name(), in.paymentId(), in.companyId(), in.status().name(),
        in.userId(), in.requestId(), in.at(), changes));
    return null;
  }
}
