package com.lesconstructionssapete.stempyerpserver.modules.tax.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxAdminRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A jurisdiction's parent id; empty for a top jurisdiction. */
public class FindJurisdictionParentOperation implements Operation<FindJurisdictionParentOperation.Input, Optional<Long>> {

  public record Input(long companyId, long jurisdictionId) {
  }

  private final TaxAdminRepository taxes;

  public FindJurisdictionParentOperation(TaxAdminRepository taxes) {
    this.taxes = taxes;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Input in) {
    return taxes.jurisdictionParent(uow, in.companyId(), in.jurisdictionId());
  }
}
