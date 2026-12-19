package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PaymentRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PaymentRepository.PaymentRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A back-office payment of the company, locked until the caller ends: two reversals run one after the other. */
public class LockPaymentOperation implements Operation<LockPaymentOperation.Input, Optional<PaymentRow>> {

  public record Input(long companyId, long paymentId) {
  }

  private final PaymentRepository payments;

  public LockPaymentOperation(PaymentRepository payments) {
    this.payments = payments;
  }

  @Override
  public Optional<PaymentRow> execute(UnitOfWork uow, Input in) {
    return payments.lock(uow, in.companyId(), in.paymentId());
  }
}
