package com.lesconstructionssapete.stempyerpserver.modules.tax.operations;

import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxSetupRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether a stored rule of the jurisdiction and category is valid on some day of [from, to] (to null: open). */
public class CheckTaxRuleOverlapOperation implements Operation<CheckTaxRuleOverlapOperation.Input, Boolean> {

  public record Input(long companyId, long jurisdictionId, long categoryId, LocalDate from, LocalDate to) {
  }

  private final TaxSetupRepository taxes;

  public CheckTaxRuleOverlapOperation(TaxSetupRepository taxes) {
    this.taxes = taxes;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return taxes.ruleOverlaps(uow, in.companyId(), in.jurisdictionId(), in.categoryId(), in.from(), in.to());
  }
}
