package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.util.Collection;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.ReasonRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live reason codes among these codes (disabled ones included). */
public class FindReasonCodesOperation implements Operation<FindReasonCodesOperation.Input, List<ReasonRow>> {

  public record Input(long companyId, Collection<String> codes) {
  }

  private final PricingRepository repository;

  public FindReasonCodesOperation(PricingRepository repository) {
    this.repository = repository;
  }

  @Override
  public List<ReasonRow> execute(UnitOfWork uow, Input in) {
    return repository.reasonCodes(uow, in.companyId(), in.codes());
  }
}
