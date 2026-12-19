package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PaymentRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PaymentRepository.MethodRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live payment method of the company (docs/ARCHITECTURE.md §33.15 step 7), enabled or not. */
public class FindPaymentMethodOperation implements Operation<FindPaymentMethodOperation.Input, Optional<MethodRow>> {

  public record Input(long companyId, long methodId) {
  }

  private final PaymentRepository payments;

  public FindPaymentMethodOperation(PaymentRepository payments) {
    this.payments = payments;
  }

  @Override
  public Optional<MethodRow> execute(UnitOfWork uow, Input in) {
    return payments.method(uow, in.companyId(), in.methodId());
  }
}
