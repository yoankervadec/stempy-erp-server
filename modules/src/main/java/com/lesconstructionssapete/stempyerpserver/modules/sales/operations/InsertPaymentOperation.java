package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PaymentRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PaymentRepository.NewPayment;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Writes a posted payment (docs/ARCHITECTURE.md §33.15 step 7), numbered,
 * before the entries that name it as their source: its id.
 */
public class InsertPaymentOperation implements Operation<InsertPaymentOperation.Input, Long> {

  public record Input(long companyId, NewPayment payment, Instant at, long userId) {
  }

  private final PaymentRepository payments;

  public InsertPaymentOperation(PaymentRepository payments) {
    this.payments = payments;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    return payments.insert(uow, new WriteContext(in.companyId(), in.userId(), in.at()), in.payment());
  }
}
