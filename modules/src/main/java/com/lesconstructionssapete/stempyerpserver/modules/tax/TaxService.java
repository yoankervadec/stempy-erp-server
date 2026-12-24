package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.FindTaxCategoryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.FindTaxExemptionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.ListTaxExemptionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.LoadTaxRuleSetOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * TaxApi: reads the tax data with the caller's transaction, then calculates.
 * Opens no transaction of its own, so a document computes its taxes in the
 * same transaction that saves them.
 */
public class TaxService implements TaxApi {

  private final LoadTaxRuleSetOperation loadRules;
  private final TaxCalculator calculator;
  private final FindTaxCategoryOperation findCategory;
  private final FindTaxExemptionOperation findExemption;
  private final ListTaxExemptionsOperation listExemptions;

  public TaxService(LoadTaxRuleSetOperation loadRules, TaxCalculator calculator,
      FindTaxCategoryOperation findCategory, FindTaxExemptionOperation findExemption,
      ListTaxExemptionsOperation listExemptions) {
    this.loadRules = loadRules;
    this.calculator = calculator;
    this.findCategory = findCategory;
    this.findExemption = findExemption;
    this.listExemptions = listExemptions;
  }

  @Override
  public Optional<Exemption> exemption(UnitOfWork uow, long companyId, String code) {
    Objects.requireNonNull(uow, "uow");
    return code == null || code.isBlank() ? Optional.empty()
        : findExemption.execute(uow, new FindTaxExemptionOperation.Input(companyId, code));
  }

  @Override
  public List<Exemption> enabledExemptions(UnitOfWork uow, long companyId) {
    return listExemptions.execute(uow, new ListTaxExemptionsOperation.Input(companyId));
  }

  @Override
  public boolean isCategory(UnitOfWork uow, long companyId, String code) {
    Objects.requireNonNull(uow, "uow");
    return code != null && !code.isBlank()
        && findCategory.execute(uow, new FindTaxCategoryOperation.Input(companyId, code));
  }

  @Override
  public TaxResult calculate(UnitOfWork uow, long companyId, TaxRequest request) {
    Objects.requireNonNull(uow, "uow");
    Objects.requireNonNull(request, "request");
    return calculator.calculate(request, loadRules.execute(uow, companyId));
  }
}
