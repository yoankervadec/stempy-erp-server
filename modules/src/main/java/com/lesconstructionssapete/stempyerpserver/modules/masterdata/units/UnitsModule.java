package com.lesconstructionssapete.stempyerpserver.modules.masterdata.units;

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
 * Master data: units of measure (docs/ARCHITECTURE.md §24). Each company's
 * own records, with no rules beyond their field declarations, served by the
 * generic EntityEndpoints:
 *
 * <pre>
 * QUERY /masterdata/units-of-measure   GET / PATCH /masterdata/units-of-measure/{id}   POST
 * </pre>
 *
 * No DELETE: a unit is disabled instead.
 *
 * Depends on the users module (created_by / updated_by relations); must come
 * before masterdata.items, whose products point at units.
 */
public class UnitsModule implements ERPModule {

  /** No DELETE: these records are disabled, never deleted. */
  private static final Action[] ROUTES = {Action.READ, Action.CREATE, Action.UPDATE};

  static final String PERMISSION = "masterdata.unitOfMeasure";

  @Override
  public String name() {
    return "masterdata.units";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions.declareEntity(PERMISSION, "units of measure", ROUTES);
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(UnitOfMeasure.class);
  }

  /** A profile's units-of-measure.json. */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    steps.register(new EntitySetupStep("units-of-measure", UnitOfMeasure.DEF, serviceRegistry.get(EntityEndpoints.class),
        serviceRegistry.get(DocumentEndpoints.class)));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    EntityEndpoints crud = serviceRegistry.get(EntityEndpoints.class);
    crud.register(routes, "/masterdata/units-of-measure", UnitOfMeasure.DEF, PERMISSION, ROUTES);
    crud.layout(UnitOfMeasure.DEF, RecordLayout.of(UnitOfMeasure.DEF)
        .section("general", 2, UnitOfMeasure.CODE, UnitOfMeasure.DESCRIPTION, UnitOfMeasure.DECIMALS,
            UnitOfMeasure.IS_ENABLED));
  }
}
