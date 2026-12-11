package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.time.Clock;

import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.CheckTaxRuleOverlapOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.CreateTaxRowOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.FindTaxCategoryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxSetupRepository.Table;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.FindTaxIdOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.LoadTaxRuleSetOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupStep;

/**
 * Sales taxes (docs/ARCHITECTURE.md §19): publishes TaxApi. No routes and no
 * entities yet: a company's tax data comes from its setup profiles
 * (docs/ARCHITECTURE.md §34, TaxSetupService).
 */
public class TaxModule implements ERPModule {

  private final TaxRepository repository = new TaxRepository();
  private final Clock clock;

  public TaxModule(Clock clock) {
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "tax";
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    // none yet: rates, groups and rules have no admin API
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    serviceRegistry.register(TaxApi.class,
        new TaxService(new LoadTaxRuleSetOperation(repository), new TaxCalculator(),
            new FindTaxCategoryOperation(repository)));
  }

  /** The tax data of a setup profile, file by file in this order (TaxSetupService). */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    var writes = new TaxSetupRepository();
    var setup = new TaxSetupService(clock, new FindTaxIdOperation(writes), new CheckTaxRuleOverlapOperation(writes),
        new CreateTaxRowOperation(writes));
    steps.register(SetupStep.of(TaxSetupService.JURISDICTIONS,
            (uow, ctx, row) -> setup.existingCode(uow, ctx, row, Table.JURISDICTION), setup::jurisdiction))
        .register(SetupStep.of(TaxSetupService.CATEGORIES,
            (uow, ctx, row) -> setup.existingCode(uow, ctx, row, Table.CATEGORY), setup::category))
        .register(SetupStep.of(TaxSetupService.RATES,
            (uow, ctx, row) -> setup.existingCode(uow, ctx, row, Table.RATE), setup::rate))
        .register(SetupStep.of(TaxSetupService.GROUPS,
            (uow, ctx, row) -> setup.existingCode(uow, ctx, row, Table.GROUP), setup::group))
        .register(SetupStep.of(TaxSetupService.RULES, setup::existingRule, setup::rule));
  }
}
