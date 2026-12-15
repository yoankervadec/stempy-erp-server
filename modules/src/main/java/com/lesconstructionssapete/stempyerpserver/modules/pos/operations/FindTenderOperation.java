package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.Tender;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A tender type of the company, live or not; empty when it is another company's or unknown. */
public class FindTenderOperation implements Operation<FindTenderOperation.Input, Optional<Tender>> {

  public record Input(long companyId, long tenderTypeId) {
  }

  private final PosCheckoutRepository checkout;

  public FindTenderOperation(PosCheckoutRepository checkout) {
    this.checkout = checkout;
  }

  @Override
  public Optional<Tender> execute(UnitOfWork uow, Input in) {
    return checkout.tender(uow, in.companyId(), in.tenderTypeId());
  }
}
