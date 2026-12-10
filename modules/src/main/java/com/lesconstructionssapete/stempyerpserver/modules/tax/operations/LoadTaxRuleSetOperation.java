package com.lesconstructionssapete.stempyerpserver.modules.tax.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxRepository;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxRuleSet;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Loads the enabled tax data into a TaxRuleSet. The tables are small (a few
 * hundred rows at most), so everything is read; the rule set picks what is
 * valid on the document date. Input: the company, whose tax data it is.
 */
public class LoadTaxRuleSetOperation implements Operation<Long, TaxRuleSet> {

  private final TaxRepository taxes;

  public LoadTaxRuleSetOperation(TaxRepository taxes) {
    this.taxes = taxes;
  }

  @Override
  public TaxRuleSet execute(UnitOfWork uow, Long companyId) {
    long c = companyId;
    return new TaxRuleSet(taxes.jurisdictionCodes(uow, c), taxes.categoryCodes(uow, c), taxes.groupCodes(uow, c),
        taxes.rates(uow, c), taxes.groupLines(uow, c), taxes.rules(uow, c));
  }
}
