package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.StoredPayment;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A cart's payments, voided ones included, in the order taken. */
public class LoadPaymentsOperation implements Operation<LoadPaymentsOperation.Input, List<StoredPayment>> {

  public record Input(long companyId, long transactionId) {
  }

  private final PosCheckoutRepository checkout;

  public LoadPaymentsOperation(PosCheckoutRepository checkout) {
    this.checkout = checkout;
  }

  @Override
  public List<StoredPayment> execute(UnitOfWork uow, Input in) {
    return checkout.payments(uow, in.companyId(), in.transactionId());
  }
}
