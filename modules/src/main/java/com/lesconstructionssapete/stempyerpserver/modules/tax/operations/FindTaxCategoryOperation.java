package com.lesconstructionssapete.stempyerpserver.modules.tax.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether a tax category code is an enabled category. Input: the code. */
public class FindTaxCategoryOperation implements Operation<String, Boolean> {

  private final TaxRepository taxes;

  public FindTaxCategoryOperation(TaxRepository taxes) {
    this.taxes = taxes;
  }

  @Override
  public Boolean execute(UnitOfWork uow, String code) {
    return taxes.categoryEnabled(uow, code);
  }
}
