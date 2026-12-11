package com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.EntitySetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Master data: currencies (docs/ARCHITECTURE.md §24). Each company's own
 * records, with no rules beyond their field declarations, served by the generic
 * EntityEndpoints:
 *
 * <pre>
 * QUERY /masterdata/currencies   GET / PATCH /masterdata/currencies/{id}   POST
 * </pre>
 *
 * No DELETE: a currency is disabled instead.
 *
 * Depends on the users module (created_by / updated_by relations); must come
 * before masterdata.items, whose products point at currencies.
 */
public class CurrenciesModule implements ERPModule {

  /** No DELETE: these records are disabled, never deleted. */
  private static final Action[] ROUTES = {Action.READ, Action.CREATE, Action.UPDATE};

  static final String PERMISSION = "masterdata.currency";

  @Override
  public String name() {
    return "masterdata.currencies";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions.declareEntity(PERMISSION, "currencies", ROUTES);
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(Currency.class);
  }

  /** A profile's currencies.json; the company's base currency is added by the setup itself. */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    steps.register(new EntitySetupStep("currencies", Currency.DEF, serviceRegistry.get(EntityEndpoints.class),
        serviceRegistry.get(DocumentEndpoints.class)));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    EntityEndpoints crud = serviceRegistry.get(EntityEndpoints.class);
    crud.register(routes, "/masterdata/currencies", Currency.DEF, PERMISSION, ROUTES);
    crud.layout(Currency.DEF, RecordLayout.of(Currency.DEF)
        .section("general", 2, Currency.CODE, Currency.NAME, Currency.IS_ENABLED));
  }
}
