package com.lesconstructionssapete.stempyerpserver.modules.tax;

import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.FindTaxCategoryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.LoadTaxRuleSetOperation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;

/**
 * Sales taxes (docs/ARCHITECTURE.md §19): publishes TaxApi. No routes and no
 * entities yet; the tax data is maintained in SQL until setup profiles fill
 * it (docs/FOUNDATION.md F11).
 */
public class TaxModule implements ERPModule {

  private final TaxRepository repository = new TaxRepository();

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
}
