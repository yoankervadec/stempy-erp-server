package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindEntryCostOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindLocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindPostingLocationsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LocationHasEntriesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LockBalanceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.ProductHasEntriesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.ProductInUseOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.WriteMovementOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.IsDefaultLocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindTransferSourcesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.ProductSiteExistsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.SiteInUseOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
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
 * QUERY /inventory/product-sites   GET / PATCH / DELETE /inventory/product-sites/{id}   POST
 * </pre>
 *
 * A site is a store or a warehouse; a location is a place in a site (stock
 * room, floor, defective shelf). A product site says how a product is
 * replenished at a site and its lead time there, for the ETA.
 *
 * Step 2: the ledger and the balances, written only through InventoryApi
 * (§30.4), which this module publishes. Products inventory points at can't
 * be deleted, and products that moved stock keep their type (registered
 * with ItemsApi).
 *
 * Depends on users (created_by / updated_by relations) and masterdata.items
 * (ItemsApi, the Product relation). Will post to the GL
 * (§30.9) and be called by sales (§30.8), so it comes after gl and before
 * sales in AllModules.
 */
public class InventoryModule implements ERPModule {

  static final String SITE_PERMISSION = "inventory.site";
  static final String LOCATION_PERMISSION = "inventory.location";
  static final String PRODUCT_SITE_PERMISSION = "inventory.productSite";

  private final Clock clock;
  private final LedgerRepository ledger = new LedgerRepository();

  public InventoryModule(Clock clock) {
    // Whole seconds: what a DATETIME column stores.
    this.clock = Clock.tick(Objects.requireNonNull(clock, "clock"), Duration.ofSeconds(1));
  }

  @Override
  public String name() {
    return "inventory";
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    ItemsApi items = serviceRegistry.get(ItemsApi.class);
    serviceRegistry.register(InventoryApi.class, new InventoryPostingService(items,
        serviceRegistry.get(CompanyApi.class), clock, new FindPostingLocationsOperation(ledger),
        new FindEntryCostOperation(ledger), new LockBalanceOperation(ledger), new WriteMovementOperation(ledger)));
    var inUse = new ProductInUseOperation(ledger);
    var hasEntries = new ProductHasEntriesOperation(ledger);
    items.addUsageCheck((uow, companyId, productId) ->
        inUse.execute(uow, new ProductInUseOperation.Input(companyId, productId)));
    items.addStockCheck((uow, companyId, productId) ->
        hasEntries.execute(uow, new ProductHasEntriesOperation.Input(companyId, productId)));
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions
        .declareEntity(SITE_PERMISSION, "sites")
        .declareEntity(LOCATION_PERMISSION, "locations")
        .declareEntity(PRODUCT_SITE_PERMISSION, "products by site");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(Site.class, Location.class, ProductSite.class);
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    InventoryRepository repository = new InventoryRepository();
    EntityEndpoints crud = serviceRegistry.get(EntityEndpoints.class);

    crud.register(routes, "/inventory/sites", Site.DEF, SITE_PERMISSION);
    crud.rules(Site.DEF, new SiteService(new FindLocationOperation(repository),
        new SiteInUseOperation(repository)));
    crud.layout(Site.DEF, RecordLayout.of(Site.DEF)
        .section("general", 2, Site.CODE, Site.NAME, Site.KIND, Site.DEFAULT_LOCATION_ID, Site.IS_ENABLED)
        .section("address", 2, Site.ADDRESS_LINE1, Site.ADDRESS_LINE2, Site.CITY, Site.PROVINCE_CODE,
            Site.POSTAL_CODE, Site.COUNTRY_CODE)
        .collection(Site.LOCATIONS_REL, c -> c
            .columns(Location.CODE, Location.NAME, Location.PURPOSE, Location.IS_SELLABLE, Location.IS_ENABLED))
        .promoted(Site.NAME, Site.KIND)
        .tab(RecordLayout.HISTORY));

    crud.register(routes, "/inventory/locations", Location.DEF, LOCATION_PERMISSION);
    crud.rules(Location.DEF, new LocationService(new IsDefaultLocationOperation(repository),
        new LocationHasEntriesOperation(ledger)));
    crud.layout(Location.DEF, RecordLayout.of(Location.DEF)
        .section("general", 2, Location.CODE, Location.NAME, Location.SITE_ID, Location.PURPOSE,
            Location.IS_ENABLED)
        .section("stock", 2, Location.IS_SELLABLE, Location.NEGATIVE_POLICY)
        .tab(RecordLayout.HISTORY));

    crud.register(routes, "/inventory/product-sites", ProductSite.DEF, PRODUCT_SITE_PERMISSION);
    crud.rules(ProductSite.DEF, new ProductSiteService(serviceRegistry.get(ItemsApi.class),
        new ProductSiteExistsOperation(repository), new FindTransferSourcesOperation(repository)));
    crud.layout(ProductSite.DEF, RecordLayout.of(ProductSite.DEF)
        .section("general", 2, ProductSite.PRODUCT_ID, ProductSite.SITE_ID)
        .section("replenishment", 2, ProductSite.REPLENISHMENT, ProductSite.REPLENISHED_FROM_SITE_ID,
            ProductSite.LEAD_TIME_DAYS, ProductSite.EXPECTED_RESTOCK_DATE)
        .tab(RecordLayout.HISTORY));
  }
}
