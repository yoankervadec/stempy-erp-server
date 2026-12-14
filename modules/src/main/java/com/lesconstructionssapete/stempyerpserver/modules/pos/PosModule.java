package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.time.Clock;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.CheckWalkInCustomerOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindPosSetupIdOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindStoreSiteOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.EmployeeAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.LoginThrottle;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.EntitySetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * The POS (docs/ARCHITECTURE.md §33, §37.6): its setup in the back office
 * (§33.15 step 4a: /pos/setup, /pos/tender-types, /pos/stores,
 * /pos/registers, under posAdmin.* permissions, since pos.* ones are the
 * POS roles' own), and its sign-in: an employee's staff ID and PIN open a
 * POS session on a store's workstation, under the store account's session.
 *
 * Publishes EmployeeAccess, used by the platform's AuthFilter on each request
 * made with a POS session.
 *
 * Uses users (POS sessions), gl (the accounts), customers (a store's walk-in
 * customer), devices (the workstation, the store account), inventory (the
 * store) and staff (the PIN, POS permissions, a store's sales staff), so it
 * comes after them in AllModules.
 */
public class PosModule implements ERPModule {

  /** A till locks after this many failed sign-ins in the lockout window, whoever they were for. */
  public static final int TILL_MAX_FAILURES = 20;

  static final String SETUP = "posAdmin.setup";
  static final String TENDER_TYPE = "posAdmin.tenderType";
  static final String STORE = "posAdmin.store";
  static final String REGISTER = "posAdmin.register";
  public static final String SETUP_PATH = "/pos/setup";
  public static final String TENDER_TYPES_PATH = "/pos/tender-types";
  public static final String STORES_PATH = "/pos/stores";
  public static final String REGISTERS_PATH = "/pos/registers";

  private final PosSetupRepository setupRepository = new PosSetupRepository();

  private final LoginThrottle tillThrottle;
  private final Clock clock;
  private PosService service; // built in registerServices, used by registerRoutes

  /**
   * @param tillThrottle failed sign-ins per workstation (TILL_MAX_FAILURES in
   *                     the login lockout window); each staff ID is also
   *                     throttled by StaffApi.checkPin
   */
  public PosModule(LoginThrottle tillThrottle, Clock clock) {
    this.tillThrottle = Objects.requireNonNull(tillThrottle, "tillThrottle");
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "pos";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions.declare(PosService.SIGN_IN, "Sell at the POS: sign in to a till with a staff ID and PIN")
        .declareEntity(SETUP, "the POS setup (the accounts the POS posts to)")
        .declareEntity(TENDER_TYPE, "tender types (how customers pay at the POS)")
        .declareEntity(STORE, "POS stores (a store site's POS policies)")
        .declareEntity(REGISTER, "POS registers (a store's tills and their workstations)");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(PosSetup.class, TenderType.class, PosStore.class, PosRegister.class);
  }

  /**
   * A profile's pos-setup.json (one per company) and tender-types.json (by
   * code). Stores and registers are the company's own: no profile has them.
   */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);
    DocumentEndpoints documents = serviceRegistry.get(DocumentEndpoints.class);
    steps.register(EntitySetupStep.onePerCompany("pos-setup", PosSetup.DEF, entities, documents))
        .register(new EntitySetupStep("tender-types", TenderType.DEF, entities, documents));
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    service = new PosService(serviceRegistry.get(UnitOfWorkFactory.class), serviceRegistry.get(UsersApi.class),
        serviceRegistry.get(DevicesApi.class), serviceRegistry.get(InventoryApi.class),
        serviceRegistry.get(StaffApi.class), tillThrottle, clock);
    serviceRegistry.register(EmployeeAccess.class, service);
    var walkIn = new CheckWalkInCustomerOperation(setupRepository);
    serviceRegistry.get(CustomersApi.class).addUsageCheck((uow, companyId, customerId) ->
        walkIn.execute(uow, new CheckWalkInCustomerOperation.Input(companyId, customerId)));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    new PosController(service).register(routes);

    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);
    GeneralLedgerApi generalLedger = serviceRegistry.get(GeneralLedgerApi.class);

    entities.register(routes, SETUP_PATH, PosSetup.DEF, SETUP);
    entities.rules(PosSetup.DEF, new PosSetupService(generalLedger, new FindPosSetupIdOperation(setupRepository)));
    entities.layout(PosSetup.DEF, RecordLayout.of(PosSetup.DEF)
        .section("accounts", 2, PosSetup.SAFE_ACCOUNT_ID, PosSetup.OVER_SHORT_ACCOUNT_ID,
            PosSetup.ROUNDING_ACCOUNT_ID, PosSetup.DEPOSITS_ACCOUNT_ID));

    entities.register(routes, TENDER_TYPES_PATH, TenderType.DEF, TENDER_TYPE);
    entities.rules(TenderType.DEF, new TenderTypeRules(generalLedger));
    entities.layout(TenderType.DEF, RecordLayout.of(TenderType.DEF)
        .section("general", 2, TenderType.CODE, TenderType.NAME, TenderType.KIND, TenderType.GL_ACCOUNT_ID,
            TenderType.SORT_ORDER, TenderType.IS_ENABLED)
        .section("behaviour", 2, TenderType.IS_COUNTED, TenderType.OPENS_DRAWER, TenderType.GIVES_CHANGE,
            TenderType.MAY_REFUND));

    entities.register(routes, STORES_PATH, PosStore.DEF, STORE);
    entities.rules(PosStore.DEF, new PosStoreRules(serviceRegistry.get(InventoryApi.class),
        serviceRegistry.get(CustomersApi.class), serviceRegistry.get(StaffApi.class)));
    entities.layout(PosStore.DEF, RecordLayout.of(PosStore.DEF)
        .section("general", 2, PosStore.CODE, PosStore.NAME, PosStore.SITE_ID, PosStore.WALK_IN_CUSTOMER_ID,
            PosStore.DEFAULT_SALES_STAFF_ID, PosStore.GL_DIMENSION_VALUE_ID, PosStore.IS_ENABLED)
        .section("policies", 2, PosStore.RETURN_DAYS, PosStore.PRICE_ADJUSTMENT_DAYS,
            PosStore.MINIMUM_DEPOSIT_PERCENT, PosStore.MAX_CASH_REFUND)
        .section("receipt", 2, PosStore.RECEIPT_HEADER_FR, PosStore.RECEIPT_HEADER_EN, PosStore.RECEIPT_FOOTER_FR,
            PosStore.RECEIPT_FOOTER_EN));

    entities.register(routes, REGISTERS_PATH, PosRegister.DEF, REGISTER);
    entities.rules(PosRegister.DEF, new PosRegisterService(serviceRegistry.get(DevicesApi.class), generalLedger,
        new FindStoreSiteOperation(setupRepository)));
    entities.layout(PosRegister.DEF, RecordLayout.of(PosRegister.DEF)
        .section("general", 2, PosRegister.CODE, PosRegister.NAME, PosRegister.STORE_ID,
            PosRegister.WORKSTATION_ID, PosRegister.IS_ENABLED)
        .section("cash", 2, PosRegister.HAS_CASH_DRAWER, PosRegister.CASH_ACCOUNT_ID));
  }
}
