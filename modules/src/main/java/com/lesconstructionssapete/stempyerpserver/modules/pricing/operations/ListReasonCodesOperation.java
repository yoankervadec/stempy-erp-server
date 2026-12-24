package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.ReasonRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live, enabled reason codes, by kind then code. */
public class ListReasonCodesOperation implements Operation<ListReasonCodesOperation.Input, List<ReasonRow>> {

  public record Input(long companyId) {
  }

  private final PricingRepository repository;

  public ListReasonCodesOperation(PricingRepository repository) {
    this.repository = repository;
  }

  @Override
  public List<ReasonRow> execute(UnitOfWork uow, Input in) {
    return repository.enabledReasonCodes(uow, in.companyId());
  }
}
