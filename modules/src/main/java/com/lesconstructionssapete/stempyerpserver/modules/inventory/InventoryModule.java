package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindLocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.IsDefaultLocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.SiteHasLocationsOperation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Inventory (docs/ARCHITECTURE.md §30). Step 1: where stock lives, on the
 * generic entity routes:
 *
 * <pre>
 * QUERY /inventory/sites       GET / PATCH / DELETE /inventory/sites/{id}       POST
 * QUERY /inventory/locations   GET / PATCH / DELETE /inventory/locations/{id}   POST
 * </pre>
 *
 * A site is a store or a warehouse; a location is a place in a site (stock
 * room, floor, defective shelf). The ledger, balances and InventoryApi come
 * with step 2.
 *
 * Depends on users (created_by / updated_by relations). Will post to the GL
 * (§30.9) and be called by sales (§30.8), so it comes after gl and before
 * sales in AllModules.
 */
public class InventoryModule implements ERPModule {

  static final String SITE_PERMISSION = "inventory.site";
  static final String LOCATION_PERMISSION = "inventory.location";

  @Override
  public String name() {
    return "inventory";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions
        .declareEntity(SITE_PERMISSION, "sites")
        .declareEntity(LOCATION_PERMISSION, "locations");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(Site.class, Location.class);
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    InventoryRepository repository = new InventoryRepository();
    EntityEndpoints crud = serviceRegistry.get(EntityEndpoints.class);

    crud.register(routes, "/inventory/sites", Site.DEF, SITE_PERMISSION);
    crud.rules(Site.DEF, new SiteService(new FindLocationOperation(repository),
        new SiteHasLocationsOperation(repository)));
    crud.layout(Site.DEF, RecordLayout.of(Site.DEF)
        .section("general", 2, Site.CODE, Site.NAME, Site.KIND, Site.DEFAULT_LOCATION_ID, Site.IS_ENABLED)
        .section("address", 2, Site.ADDRESS_LINE1, Site.ADDRESS_LINE2, Site.CITY, Site.PROVINCE_CODE,
            Site.POSTAL_CODE, Site.COUNTRY_CODE)
        .collection(Site.LOCATIONS_REL, c -> c
            .columns(Location.CODE, Location.NAME, Location.PURPOSE, Location.IS_SELLABLE, Location.IS_ENABLED))
        .promoted(Site.NAME, Site.KIND)
        .tab(RecordLayout.HISTORY));

    crud.register(routes, "/inventory/locations", Location.DEF, LOCATION_PERMISSION);
    crud.rules(Location.DEF, new LocationService(new IsDefaultLocationOperation(repository)));
    crud.layout(Location.DEF, RecordLayout.of(Location.DEF)
        .section("general", 2, Location.CODE, Location.NAME, Location.SITE_ID, Location.PURPOSE,
            Location.IS_ENABLED)
        .section("stock", 2, Location.IS_SELLABLE, Location.NEGATIVE_POLICY)
        .tab(RecordLayout.HISTORY));
  }
}
