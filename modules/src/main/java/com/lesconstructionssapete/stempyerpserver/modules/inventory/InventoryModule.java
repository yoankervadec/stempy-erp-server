package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.time.Clock;
import java.time.Duration;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.AddReservedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.ConsumeReservationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindCompanyPolicyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindDemandLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindDemandOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindStockKeysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LoadAllocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.WriteAllocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.WriteDemandOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindOnHandOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindSetupIdOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindLocationsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindSitesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.ListSellableLocationsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LinkJournalEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LoadAvailabilityOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LoadPostingSetupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LockJournalOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.MarkJournalPostedOperation;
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
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentType;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentTypes;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.DefaultSchedule;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobType;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.EntitySetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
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
 * (§30.4), which this module publishes.
 *
 * Step 3: the inventory setup at /inventory/setup (a document: the GL
 * accounts, the company's negative stock policy, accounts per product
 * category as its lines) and inventory journals at /inventory/journals,
 * drafts on the document routes, posted by POST /inventory/journals/{id}/post
 * (the "post" action, also on selected drafts at .../post/bulk): numbered
 * IJ-000001, stock moved, one GL entry (§30.8, §30.9). Products inventory points at can't
 * be deleted, and products that moved stock keep their type (registered
 * with ItemsApi).
 *
 * Step 4: GET /inventory/availability (also InventoryApi.availability, for
 * the POS): per product and site, on hand, reserved, available, and the ETA
 * of what isn't (§30.5, §30.6).
 *
 * Step 9a (§33.15): reservations. Documents say what their lines want
 * through InventoryApi.demand / release; the inventory.reservations.allocate
 * job decides every minute what they hold; postings of a reserved line give
 * its reservation up (Movement.reservedFor). Both listed read-only, at QUERY
 * /inventory/demands and /inventory/reservations.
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
  static final String SETUP_PERMISSION = "inventory.setup";
  static final String JOURNAL_PERMISSION = "inventory.journal";
  static final String RESERVATION_PERMISSION = "inventory.reservation";
  public static final String JOURNALS_PATH = "/inventory/journals";

  /** Offered on a draft journal to holders of inventory.journal.post. */
  static final ResourceAction POST = ResourceAction.onRecord("post").post("/post")
      .permission(InventoryJournalPostingService.POST_PERMISSION).confirm()
      .when(row -> !InventoryJournalService.posted(row));

  private final Clock clock;
  private final LedgerRepository ledger = new LedgerRepository();
  private final InventoryJournalRepository journals = new InventoryJournalRepository();
  private final InventoryRepository repository = new InventoryRepository();
  private final FindPostingLocationsOperation findPostingLocations = new FindPostingLocationsOperation(ledger);
  private final FindCompanyPolicyOperation findCompanyPolicy = new FindCompanyPolicyOperation(ledger);
  private InventoryApi inventory; // built in registerServices, used by registerRoutes
  private AvailabilityService availability; // idem
  private ReservationService reservations; // built in registerServices, used by registerJobs

  public InventoryModule(Clock clock) {
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "inventory";
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    ItemsApi items = serviceRegistry.get(ItemsApi.class);
    var reservationRepository = new ReservationRepository();
    var lockBalance = new LockBalanceOperation(ledger);
    var posting = new InventoryPostingService(items, serviceRegistry.get(CompanyApi.class), clock,
        findPostingLocations, new FindEntryCostOperation(ledger), lockBalance,
        new WriteMovementOperation(ledger), findCompanyPolicy, new LinkJournalEntryOperation(ledger),
        new ConsumeReservationOperation(reservationRepository), new AddReservedOperation(ledger));
    reservations = new ReservationService(serviceRegistry.get(UnitOfWorkFactory.class), items, clock,
        findPostingLocations, new FindDemandOperation(reservationRepository),
        new WriteDemandOperation(reservationRepository), new FindDemandLinesOperation(reservationRepository),
        new FindStockKeysOperation(reservationRepository), lockBalance,
        new LoadAllocationOperation(reservationRepository),
        new WriteAllocationOperation(ledger, reservationRepository));
    availability = new AvailabilityService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(PermissionChecker.class), items, new LoadAvailabilityOperation(repository));
    inventory = new InventoryApiService(posting, reservations, availability, new FindSitesOperation(repository),
        new FindLocationsOperation(repository), new LoadPostingSetupOperation(journals),
        new ListSellableLocationsOperation(repository));
    serviceRegistry.register(InventoryApi.class, inventory);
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
        .declareEntity(PRODUCT_SITE_PERMISSION, "products by site")
        .declareEntity(SETUP_PERMISSION, "the inventory posting setup")
        .declareEntity(RESERVATION_PERMISSION, "reservations: what orders want and hold", Action.READ)
        .declareEntity(JOURNAL_PERMISSION, "inventory journals (drafts: posted ones are never changed or deleted)")
        .declare(InventoryJournalPostingService.POST_PERMISSION,
            "Post inventory journals: move their stock and record them in the general ledger")
        .declare(AvailabilityService.READ, "See what is available of products at each site, and when more arrives");
  }

  @Override
  public void registerDocumentTypes(DocumentTypes documentTypes) {
    documentTypes.register(DocumentType.of(InventoryJournalPostingService.DOCUMENT_TYPE, "Inventory journals")
        .withGaplessSeries("IJ", "IJ-{SEQ:6}"));
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(Site.class, Location.class, ProductSite.class, InventorySetup.class,
        InventoryCategoryAccount.class, InventoryJournal.class, InventoryJournalLine.class, InventoryDemand.class,
        InventoryReservation.class);
  }

  /** Every minute: what orders want, allocated from the stock nobody holds (§30.5). */
  @Override
  public void registerJobs(Scheduler scheduler, ServiceRegistry serviceRegistry) {
    scheduler.register(JobType.of(ReservationService.ALLOCATE_JOB,
        "Reserves stock for the order lines that want it, oldest order first",
        reservations::allocate)
        .withTimeout(Duration.ofMinutes(10))
        .withScope(JobType.Scope.SYSTEM)
        .withDefaultSchedule(DefaultSchedule.interval("Allocate reservations", "PT1M")));
  }

  /**
   * A profile's sites.json (a site with its locations, SiteSetupStep) and
   * inventory-setup.json (the setup document, its category lines included).
   */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);
    steps.register(new SiteSetupStep(entities))
        .register(EntitySetupStep.onePerCompany("inventory-setup", InventorySetup.DEF, entities,
            serviceRegistry.get(DocumentEndpoints.class)));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    EntityEndpoints crud = serviceRegistry.get(EntityEndpoints.class);
    ItemsApi items = serviceRegistry.get(ItemsApi.class);

    crud.register(routes, "/inventory/sites", Site.DEF, SITE_PERMISSION);
    crud.rules(Site.DEF, new SiteService(new FindLocationOperation(repository),
        new SiteInUseOperation(repository)));
    crud.layout(Site.DEF, RecordLayout.of(Site.DEF)
        .section("general", 2, Site.CODE, Site.NAME, Site.KIND, Site.DEFAULT_LOCATION_ID, Site.IS_ENABLED)
        .section("address", 2, Site.ADDRESS_LINE1, Site.ADDRESS_LINE2, Site.CITY, Site.PROVINCE_CODE,
            Site.POSTAL_CODE, Site.COUNTRY_CODE)
        .collection(Site.LOCATIONS_REL, c -> c
            .columns(Location.CODE, Location.NAME, Location.PURPOSE, Location.IS_SELLABLE, Location.IS_ENABLED))
        .promoted(Site.NAME, Site.KIND));

    crud.register(routes, "/inventory/locations", Location.DEF, LOCATION_PERMISSION);
    crud.rules(Location.DEF, new LocationService(new IsDefaultLocationOperation(repository),
        new LocationHasEntriesOperation(ledger)));
    crud.layout(Location.DEF, RecordLayout.of(Location.DEF)
        .section("general", 2, Location.CODE, Location.NAME, Location.SITE_ID, Location.PURPOSE,
            Location.IS_ENABLED)
        .section("stock", 2, Location.IS_SELLABLE, Location.NEGATIVE_POLICY));

    // demand and reservations, read-only (§30.5)
    crud.register(routes, "/inventory/demands", InventoryDemand.DEF, RESERVATION_PERMISSION, Action.READ);
    crud.register(routes, "/inventory/reservations", InventoryReservation.DEF, RESERVATION_PERMISSION, Action.READ);

    crud.register(routes, "/inventory/product-sites", ProductSite.DEF, PRODUCT_SITE_PERMISSION);
    crud.rules(ProductSite.DEF, new ProductSiteService(items, new ProductSiteExistsOperation(repository),
        new FindTransferSourcesOperation(repository)));
    crud.layout(ProductSite.DEF, RecordLayout.of(ProductSite.DEF)
        .section("general", 2, ProductSite.PRODUCT_ID, ProductSite.SITE_ID)
        .section("replenishment", 2, ProductSite.REPLENISHMENT, ProductSite.REPLENISHED_FROM_SITE_ID,
            ProductSite.LEAD_TIME_DAYS, ProductSite.EXPECTED_RESTOCK_DATE));

    // the setup (§30.9): a document whose lines are the accounts per product category
    DocumentEndpoints documents = serviceRegistry.get(DocumentEndpoints.class);
    GeneralLedgerApi generalLedger = serviceRegistry.get(GeneralLedgerApi.class);
    documents.register(routes, "/inventory/setup", Document.of(InventorySetup.DEF)
        .collection(InventorySetup.CATEGORY_ACCOUNTS_REL)
        .rules(new InventorySetupService(generalLedger, new FindSetupIdOperation(journals))), SETUP_PERMISSION);
    crud.layout(InventorySetup.DEF, RecordLayout.of(InventorySetup.DEF)
        .section("accounts", 2, InventorySetup.INVENTORY_ACCOUNT_ID, InventorySetup.COGS_ACCOUNT_ID,
            InventorySetup.ADJUSTMENT_ACCOUNT_ID, InventorySetup.OPENING_ACCOUNT_ID)
        .section("stock", 2, InventorySetup.NEGATIVE_POLICY)
        .collection(InventorySetup.CATEGORY_ACCOUNTS_REL, c -> c
            .columns(InventoryCategoryAccount.PRODUCT_CATEGORY_ID, InventoryCategoryAccount.INVENTORY_ACCOUNT_ID,
                InventoryCategoryAccount.COGS_ACCOUNT_ID, InventoryCategoryAccount.ADJUSTMENT_ACCOUNT_ID)
            .editable()));

    // journals (§30.8): drafts, then the post action
    Document journalDocument = Document.of(InventoryJournal.DEF)
        .collection(InventoryJournal.LINES_REL)
        .rules(new InventoryJournalService(items, findPostingLocations, new FindOnHandOperation(ledger),
            findCompanyPolicy));
    documents.register(routes, JOURNALS_PATH, journalDocument, JOURNAL_PERMISSION);
    // a journal posts journal entries of its type (§23.15 C12): a Navigate on it, and an entry's source opens it
    crud.source(InventoryJournal.DEF, InventoryJournalPostingService.DOCUMENT_TYPE);
    var posting = new InventoryJournalPostingService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(PermissionChecker.class), items, inventory, generalLedger,
        serviceRegistry.get(DocumentNumbers.class), clock, new LockJournalOperation(journals),
        new LoadPostingSetupOperation(journals),
        new MarkJournalPostedOperation(journals, serviceRegistry.get(AuditLog.class)));
    // the post action, POST /inventory/journals/{id}/post, and on selected drafts .../post/bulk (§23.15 B8)
    documents.posting(routes, JOURNALS_PATH, journalDocument, POST, posting::post);
    crud.layout(InventoryJournal.DEF, RecordLayout.of(InventoryJournal.DEF)
        .section("general", 2, InventoryJournal.POSTING_DATE, InventoryJournal.DESCRIPTION)
        .section("posting", 2, InventoryJournal.JOURNAL_NO, InventoryJournal.STATUS, InventoryJournal.POSTED_AT,
            InventoryJournal.POSTED_BY, InventoryJournal.JOURNAL_ENTRY_ID)
        .promoted(InventoryJournal.POSTING_DATE, InventoryJournal.STATUS)
        .collection(InventoryJournal.LINES_REL, c -> c
            .columns(InventoryJournalLine.LINE_TYPE, InventoryJournalLine.PRODUCT_ID,
                InventoryJournalLine.LOCATION_ID, InventoryJournalLine.QUANTITY, InventoryJournalLine.UNIT_OF_MEASURE_ID,
                InventoryJournalLine.UNIT_COST,
                InventoryJournalLine.REASON_CODE, InventoryJournalLine.AMOUNT)
            .footerSum(InventoryJournalLine.AMOUNT)
            .editable())
        .summary(InventoryJournal.TOTAL_VALUE));

    // availability and the ETA (§30.5, §30.6)
    new AvailabilityController(availability).register(routes);
  }
}