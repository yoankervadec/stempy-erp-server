package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.time.Clock;
import java.util.Map;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ChangeCartStatusOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.CheckWalkInCustomerOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.CloseSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.CompleteCartOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindCartOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindCartStoreOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindLastClosedSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindMovementOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindOpenSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindPosSetupIdOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindReceiptPrintOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindStoreSiteOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindTenderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindTillOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LinkJournalEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ListQuotesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ListSuspendedCartsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCartLimitStateOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCartLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCompletionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.InsertCustomerOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.InsertCustomerOrderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCartOrderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindOrderToPayOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.CompleteCustomerOrderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.HoldChangeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ListTillTendersOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadPosOptionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadLinesToCopyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadChangeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordCancellationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.AddCustomerOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.AddDepositOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindOrderNoOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.HoldPickupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordFulfilmentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.ReleasePickupLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.events.CustomerOrderLinesPosted;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadCountedTendersOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadPaymentsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadReceiptOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadReturnOriginalsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.SearchReceiptsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindReceiptForReturnOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadKeptByTenderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadReturnLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindReturnDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindPriceAdjustmentDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadPastPriceLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadSessionAccountsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadSessionSalesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.MarkPostVoidOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.NumberPaymentLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LockPostVoidOriginalOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.OpenSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordCashMovementOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordDrawerKickOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordPaymentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RecordReceiptPrintOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RegisterHasSessionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.SetCartApproversOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.SearchJournalOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.SettleCardPaymentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.VoidPaymentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PostedSalesInvoiceLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRegisterLink;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.ReasonCode;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxExemptionType;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.query.FilterNode;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.Idempotency;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentType;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentTypes;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.Mode;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.security.EmployeeAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.LoginThrottle;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.EntitySetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.FactBox;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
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
 * Drawer sessions at the till (§33.15 step 4b, /pos/drawer: PosDrawerService),
 * read in the back office at /pos/sessions and /pos/cash-movements. The cart
 * (§33.15 step 4c, /pos/carts: PosCartService), the register catalog
 * (/pos/catalog) and what a till reads to work (/pos/till-setup and
 * /pos/customers: PosTillSetupService; /pos/availability:
 * PosAvailabilityService). Carts are read in the back office at
 * /pos/transactions.
 *
 * Uses users (POS sessions), gl (the accounts, the session entries),
 * customers (a store's walk-in customer), devices (the workstation, the store
 * account), inventory (the store), pricing (reason codes) and staff (the PIN,
 * POS permissions, a store's sales staff), so it comes after them in
 * AllModules.
 */
public class PosModule implements ERPModule {

  private static final Logger LOGGER = LoggerFactory.getLogger(PosModule.class);

  /** A till locks after this many failed sign-ins in the lockout window, whoever they were for. */
  public static final int TILL_MAX_FAILURES = 20;

  static final String SETUP = "posAdmin.setup";
  static final String TENDER_TYPE = "posAdmin.tenderType";
  static final String STORE = "posAdmin.store";
  static final String REGISTER = "posAdmin.register";
  static final String TRANSACTION = "posAdmin.transaction";
  static final String CUSTOMER_ORDER = "posAdmin.customerOrder";
  public static final String SETUP_PATH = "/pos/setup";
  public static final String TENDER_TYPES_PATH = "/pos/tender-types";
  public static final String STORES_PATH = "/pos/stores";
  public static final String REGISTERS_PATH = "/pos/registers";
  public static final String CASH_MOVEMENTS_PATH = "/pos/cash-movements";
  public static final String TRANSACTIONS_PATH = "/pos/transactions";
  public static final String PAYMENTS_PATH = "/pos/payments";
  /** The live carts in the back office; /pos/carts is the till's. */
  public static final String CARTS_PATH = "/pos/active-carts";
  public static final String CART_LINES_PATH = "/pos/active-cart-lines";
  public static final String RECEIPT_PRINTS_PATH = "/pos/receipt-prints";
  public static final String CUSTOMER_ORDERS_PATH = "/pos/customer-orders";
  public static final String CUSTOMER_ORDER_LINES_PATH = "/pos/customer-order-lines";
  public static final String POSTED_CUSTOMER_ORDERS_PATH = "/pos/posted-customer-orders";
  public static final String POSTED_CUSTOMER_ORDER_LINES_PATH = "/pos/posted-customer-order-lines";

  private final PosSetupRepository setupRepository = new PosSetupRepository();
  private final PosSessionRepository sessionRepository = new PosSessionRepository();
  private final PosCartRepository cartRepository = new PosCartRepository();
  private final PosCheckoutRepository checkoutRepository = new PosCheckoutRepository();
  private final PosReceiptRepository receiptRepository = new PosReceiptRepository();
  private final PosReturnRepository returnRepository = new PosReturnRepository();
  private final PosCustomerOrderRepository customerOrderRepository = new PosCustomerOrderRepository();

  private final LoginThrottle tillThrottle;
  private final Clock clock;
  private final CardTerminalMode cardTerminal;
  private PosService service; // built in registerServices, used by registerRoutes
  private PosDrawerService drawer; // likewise
  private TillService tills; // likewise
  private TillApprovals approvals; // likewise

  /**
   * @param tillThrottle failed sign-ins per workstation (TILL_MAX_FAILURES in
   *                     the login lockout window); each staff ID is also
   *                     throttled by StaffApi.checkPin
   * @param cardTerminal how cards are taken at every till (pos.cardTerminal)
   */
  public PosModule(LoginThrottle tillThrottle, Clock clock, CardTerminalMode cardTerminal) {
    this.cardTerminal = Objects.requireNonNull(cardTerminal, "cardTerminal");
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
        .declareEntity(REGISTER, "POS registers (a store's tills and their workstations)")
        .declareEntity(PosDrawerController.SESSION_ADMIN, "drawer sessions, their cash movements and reports",
            Action.READ)
        .declare(PosDrawerController.OPEN, "Open a register's drawer session, counting the float")
        .declare(PosDrawerController.CLOSE, "Close a register's drawer session with a blind count")
        .declare(PosDrawerController.DROP, "Drop cash from the drawer to the safe")
        .declare(PosDrawerController.PAID_IN, "Put cash in the drawer from elsewhere (paid in)")
        .declare(PosDrawerController.PAID_OUT, "Pay a petty expense out of the drawer (paid out)")
        .declare(PosDrawerController.NO_SALE, "Open the drawer without a sale")
        .declare(PosDrawerController.REPORT, "See the drawer's X report and print the last Z report")
        .declare(PosCartService.VOID, "Void a cart with lines at the till, giving a reason")
        .declare(PosCartService.RETURN, "Take goods back at the till on their receipt, refunding them")
        .declare(PosCartService.RETURN_LATE, "Take goods back after the store's return days")
        .declare(PosCartService.RETURN_NO_RECEIPT,
            "Take goods back without a receipt, at the lowest price of the store's window")
        .declare(PosCartService.POST_VOID, "Undo a completed receipt while its drawer session is open")
        .declare(PosCartService.PRICE_HISTORICAL,
            "Sell a line at the price of a past date (an ad, a quote or a flyer), giving a reason")
        .declare(PosCartService.PRICE_ADJUST,
            "Credit the drop in price of a line sold, within the store's price adjustment days")
        .declare(PosCheckoutService.REFUND_OTHER_TENDER,
            "Refund on a tender the original receipts weren't paid with, or beyond what they kept on it")
        .declare(PosCheckoutService.ACCOUNT_OVER_LIMIT,
            "Charge a sale to the account of a customer without one, or beyond their credit limit")
        .declare(PosCheckoutService.CHEQUE_OVER_LIMIT, "Take a cheque above the store's cheque limit")
        .declare(PosCheckoutService.DEPOSIT_OVERRIDE,
            "Take a customer order with a deposit below the store's minimum")
        .declare(PosOrderChangeService.CANCEL,
            "Cancel lines of a customer order, or the whole order, and give back its deposits")
        .declare(PosReceiptService.REPRINT, "Reprint a receipt at the till, marked COPY")
        .declareEntity(TRANSACTION, "POS carts and transactions, in the back office", Action.READ)
        .declareEntity(CUSTOMER_ORDER, "customer orders taken at the POS and their lines, in the back office",
            Action.READ);
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(PosSetup.class, TenderType.class, PosStore.class, PosRegister.class,
        PosSession.class, PosCashMovement.class, PosCart.class, PosCartLine.class,
        PosTransaction.class, PosPayment.class, PosReceiptPrint.class, PosCustomerOrder.class,
        PosCustomerOrderLine.class,
        PostedCustomerOrder.class, PostedCustomerOrderLine.class);
  }

  /**
   * Receipts (§33.4, §33.15 step 4d): gapless, one counter per register, the
   * register's id padded in front ("0003-000042"). A company may change the
   * pattern; REGISTER is the only parameter.
   */
  @Override
  public void registerDocumentTypes(DocumentTypes documentTypes) {
    documentTypes.register(DocumentType.of(PosCheckoutService.RECEIPT_TYPE, "POS receipts")
        .withParameters(PosCheckoutService.RECEIPT_REGISTER)
        .withGaplessSeries("RCPT", "{" + PosCheckoutService.RECEIPT_REGISTER + ":4}-{SEQ:6}"));
    // quotes (§33.15 step 9c): per store, the store's id padded in front after a Q ("Q0003000042")
    documentTypes.register(DocumentType.of(PosCartService.QUOTE_TYPE, "POS quotes")
        .withParameters(PosCartService.QUOTE_STORE)
        .withDefaultSeries("QT", "Q{" + PosCartService.QUOTE_STORE + ":4}{SEQ:6}", Mode.GAPS_ALLOWED));
    // customer orders (§33.15 step 9d1): per store, the store's id padded in front ("0003000042")
    documentTypes.register(DocumentType.of(PosCheckoutService.ORDER_TYPE, "POS customer orders")
        .withParameters(PosCheckoutService.ORDER_STORE)
        .withDefaultSeries("CO", "{" + PosCheckoutService.ORDER_STORE + ":4}{SEQ:6}", Mode.GAPS_ALLOWED));
  }

  /**
   * A profile's pos-setup.json (one per company), tender-types.json and
   * pos-stores.json (by code; a store names its site and walk-in customer by
   * theirs, §34.8). Registers are the company's own: each has its own till
   * account and workstation, so no profile has them.
   */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);
    DocumentEndpoints documents = serviceRegistry.get(DocumentEndpoints.class);
    steps.register(EntitySetupStep.onePerCompany("pos-setup", PosSetup.DEF, entities, documents))
        .register(new EntitySetupStep("tender-types", TenderType.DEF, entities, documents))
        .register(new EntitySetupStep("pos-stores", PosStore.DEF, entities, documents));
  }

  @Override
  public void registerEventHandlers(EventBus eventBus, ServiceRegistry serviceRegistry) {
    // a customer order's delivery posted in the back office (§33.15 step 9e)
    PosDeliveryService deliveries = new PosDeliveryService(new FindOrderToPayOperation(customerOrderRepository),
        new RecordFulfilmentOperation(customerOrderRepository, serviceRegistry.get(AuditLog.class)),
        new LoadSessionAccountsOperation(sessionRepository), serviceRegistry.get(GeneralLedgerApi.class),
        new CompleteCustomerOrderOperation(customerOrderRepository, serviceRegistry.get(AuditLog.class)), clock);
    eventBus.subscribe(CustomerOrderLinesPosted.class, deliveries::onPosted);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    service = new PosService(serviceRegistry.get(UnitOfWorkFactory.class), serviceRegistry.get(UsersApi.class),
        serviceRegistry.get(DevicesApi.class), serviceRegistry.get(InventoryApi.class),
        serviceRegistry.get(StaffApi.class), tillThrottle, clock);
    serviceRegistry.register(EmployeeAccess.class, service);
    tills = new TillService(serviceRegistry.get(DevicesApi.class), serviceRegistry.get(GeneralLedgerApi.class),
        new FindTillOperation(sessionRepository),
        new FindOpenSessionOperation(sessionRepository));
    // approvals at the till count on the sign-in's throttle: both are PINs typed at that till
    approvals = new TillApprovals(serviceRegistry.get(StaffApi.class), tillThrottle,
        serviceRegistry.get(PermissionChecker.class));
    drawer = new PosDrawerService(serviceRegistry.get(UnitOfWorkFactory.class), tills,
        serviceRegistry.get(GeneralLedgerApi.class), serviceRegistry.get(PricingApi.class),
        serviceRegistry.get(StaffApi.class), serviceRegistry.get(CompanyHeaders.class),
        serviceRegistry.get(Messages.class), serviceRegistry.get(Idempotency.class), clock,
        new FindLastClosedSessionOperation(sessionRepository), new OpenSessionOperation(sessionRepository),
        new RecordCashMovementOperation(sessionRepository), new LinkJournalEntryOperation(sessionRepository),
        new LoadCountedTendersOperation(sessionRepository), new LoadSessionAccountsOperation(sessionRepository),
        new CloseSessionOperation(sessionRepository), new LoadSessionOperation(sessionRepository),
        new FindMovementOperation(sessionRepository), new FindCartOperation(cartRepository),
        new ChangeCartStatusOperation(cartRepository, serviceRegistry.get(AuditLog.class)),
        new LoadSessionSalesOperation(checkoutRepository),
        new RecordDrawerKickOperation(serviceRegistry.get(AuditLog.class)), approvals);
    var walkIn = new CheckWalkInCustomerOperation(setupRepository);
    serviceRegistry.get(CustomersApi.class).addUsageCheck((uow, companyId, customerId) ->
        walkIn.execute(uow, new CheckWalkInCustomerOperation.Input(companyId, customerId)));
  }

  /** Null: standalone. */
  private CardTerminal cardTerminal() {
    return switch (cardTerminal) {
      case NONE -> null;
      case MOCK -> {
        LOGGER.warn("{}=MOCK: card payments are approved without charging anyone", CardTerminalMode.KEY);
        yield new MockCardTerminal();
      }
    };
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    new PosController(service).register(routes);
    new PosDrawerController(drawer, serviceRegistry.get(PermissionChecker.class)).register(routes);
    new PosTillSetupController(new PosTillSetupService(serviceRegistry.get(UnitOfWorkFactory.class), tills,
        serviceRegistry.get(CompanyApi.class), serviceRegistry.get(PricingApi.class),
        serviceRegistry.get(StaffApi.class), serviceRegistry.get(TaxApi.class),
        serviceRegistry.get(InventoryApi.class), serviceRegistry.get(CustomersApi.class),
        new ListTillTendersOperation(sessionRepository), new LoadPosOptionsOperation(sessionRepository),
        new FindReturnDaysOperation(returnRepository), new FindPriceAdjustmentDaysOperation(returnRepository),
        cardTerminal),
        new PosAvailabilityService(serviceRegistry.get(UnitOfWorkFactory.class), tills,
            serviceRegistry.get(ItemsApi.class), serviceRegistry.get(InventoryApi.class)),
        serviceRegistry.get(PermissionChecker.class)).register(routes);
    registerCart(routes, serviceRegistry);

    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);
    GeneralLedgerApi generalLedger = serviceRegistry.get(GeneralLedgerApi.class);

    entities.register(routes, SETUP_PATH, PosSetup.DEF, SETUP);
    entities.rules(PosSetup.DEF, new PosSetupService(generalLedger, new FindPosSetupIdOperation(setupRepository)));
    entities.layout(PosSetup.DEF, RecordLayout.of(PosSetup.DEF)
        .section("accounts", 2, PosSetup.SAFE_ACCOUNT_ID, PosSetup.OVER_SHORT_ACCOUNT_ID,
            PosSetup.ROUNDING_ACCOUNT_ID, PosSetup.DEPOSITS_ACCOUNT_ID)
        .section("customerOrders", 2, PosSetup.ORDER_CHANGES_ANY_STORE));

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
            PosStore.MINIMUM_DEPOSIT_PERCENT)
        .section("receipt", 2, PosStore.RECEIPT_HEADER_FR, PosStore.RECEIPT_HEADER_EN, PosStore.RECEIPT_FOOTER_FR,
            PosStore.RECEIPT_FOOTER_EN));

    entities.register(routes, REGISTERS_PATH, PosRegister.DEF, REGISTER);
    entities.rules(PosRegister.DEF, new PosRegisterService(serviceRegistry.get(DevicesApi.class), generalLedger,
        new FindStoreSiteOperation(setupRepository), new RegisterHasSessionsOperation(sessionRepository),
        new FindOpenSessionOperation(sessionRepository)));
    entities.layout(PosRegister.DEF, RecordLayout.of(PosRegister.DEF)
        .section("general", 2, PosRegister.CODE, PosRegister.NAME, PosRegister.STORE_ID,
            PosRegister.WORKSTATION_ID, PosRegister.IS_ENABLED)
        .section("cash", 2, PosRegister.HAS_CASH_DRAWER, PosRegister.CASH_ACCOUNT_ID));

    // drawer sessions in the back office (§33.3): read-only, written by the till's routes
    entities.register(routes, PosDrawerController.SESSIONS_PATH, PosSession.DEF, PosDrawerController.SESSION_ADMIN,
        Action.READ);
    entities.layout(PosSession.DEF, RecordLayout.of(PosSession.DEF)
        .section("general", 2, PosSession.REGISTER_ID, PosSession.SESSION_NO, PosSession.STATUS,
            PosSession.BUSINESS_DATE, PosSession.WORKSTATION_ID)
        .section("opening", 2, PosSession.OPENED_AT, PosSession.OPENED_BY_EMPLOYEE_ID, PosSession.OPENING_FLOAT,
            PosSession.FLOAT_FROM_SAFE, PosSession.OPENING_JOURNAL_ENTRY_ID)
        .section("closing", 2, PosSession.CLOSED_AT, PosSession.CLOSED_BY_EMPLOYEE_ID, PosSession.CASH_EXPECTED,
            PosSession.CASH_COUNTED, PosSession.CASH_OVER_SHORT, PosSession.CLOSING_FLOAT,
            PosSession.CLOSING_JOURNAL_ENTRY_ID));
    entities.register(routes, CASH_MOVEMENTS_PATH, PosCashMovement.DEF, PosDrawerController.SESSION_ADMIN,
        Action.READ);
    entities.layout(PosCashMovement.DEF, RecordLayout.of(PosCashMovement.DEF)
        .section("general", 2, PosCashMovement.SESSION_ID, PosCashMovement.MOVEMENT_NO, PosCashMovement.KIND,
            PosCashMovement.AMOUNT, PosCashMovement.GL_ACCOUNT_ID, PosCashMovement.REASON_CODE,
            PosCashMovement.EMPLOYEE_ID, PosCashMovement.APPROVED_BY_EMPLOYEE_ID, PosCashMovement.JOURNAL_ENTRY_ID,
            PosCashMovement.NOTE));
  }

  /**
   * The cart at the till (§33.4, /pos/carts and /pos/catalog), and carts in
   * the back office, live and finished (registerTransactions), read-only.
   */
  private void registerCart(Routes routes, ServiceRegistry serviceRegistry) {
    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);
    CartCalculationService rules = new CartCalculationService(serviceRegistry.get(ItemsApi.class),
        serviceRegistry.get(PricingApi.class), serviceRegistry.get(TaxApi.class),
        serviceRegistry.get(CustomersApi.class), serviceRegistry.get(StaffApi.class),
        serviceRegistry.get(InventoryApi.class), serviceRegistry.get(CompanyApi.class),
        serviceRegistry.get(SalesApi.class), new FindCartStoreOperation(cartRepository),
        new LoadReturnOriginalsOperation(returnRepository), new FindOrderToPayOperation(customerOrderRepository),
        new LoadLinesToCopyOperation(customerOrderRepository));
    // written: the products alone; the payments among the cart's lines are the payment routes' (§33.5)
    Document cart = Document.of(PosCart.DEF).collection(PosCart.LINES_REL, new FilterNode.Condition(
        PosCartLine.LINE_KIND.name(), Operator.NOT_EQUALS, LineKind.PAYMENT.name())).rules(rules);
    // read, by the till's answers and the back office: every line
    Document activeCart = Document.of(PosCart.DEF).collection(PosCart.LINES_REL);
    Document transaction = Document.of(PosTransaction.DEF).collection(PosTransaction.PAYMENTS_REL);
    PosCartService carts = new PosCartService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(DocumentEndpoints.class), cart,
        new PosCartService.Views(activeCart, transaction), tills, serviceRegistry.get(ItemsApi.class),
        serviceRegistry.get(PricingApi.class), serviceRegistry.get(StaffApi.class),
        serviceRegistry.get(Idempotency.class), serviceRegistry.get(Messages.class), clock,
        new FindCartOperation(cartRepository), new LoadCartLinesOperation(cartRepository),
        new ChangeCartStatusOperation(cartRepository, serviceRegistry.get(AuditLog.class)),
        new ListSuspendedCartsOperation(cartRepository), new LoadPaymentsOperation(checkoutRepository), approvals,
        new LoadCartLimitStateOperation(cartRepository),
        new SetCartApproversOperation(cartRepository, serviceRegistry.get(AuditLog.class)),
        new LoadReturnLinesOperation(returnRepository), new LoadReturnOriginalsOperation(returnRepository),
        new FindReturnDaysOperation(returnRepository), new LockPostVoidOriginalOperation(returnRepository),
        new MarkPostVoidOperation(returnRepository, serviceRegistry.get(AuditLog.class)),
        new LoadPastPriceLinesOperation(returnRepository), new FindPriceAdjustmentDaysOperation(returnRepository),
        serviceRegistry.get(DocumentNumbers.class), new ListQuotesOperation(cartRepository),
        new ReleasePickupLinesOperation(customerOrderRepository), serviceRegistry.get(CustomersApi.class),
        new NumberPaymentLinesOperation(cartRepository));
    AuditLog audit = serviceRegistry.get(AuditLog.class);
    PosPickupService pickups = new PosPickupService(serviceRegistry.get(UnitOfWorkFactory.class), tills, carts,
        serviceRegistry.get(CustomersApi.class), serviceRegistry.get(InventoryApi.class),
        serviceRegistry.get(SalesApi.class), new FindOrderToPayOperation(customerOrderRepository),
        new FindOrderNoOperation(customerOrderRepository), new LoadOrderLinesOperation(customerOrderRepository),
        new HoldPickupOperation(customerOrderRepository, audit), clock);
    PosOrderChangeService changes = new PosOrderChangeService(serviceRegistry.get(UnitOfWorkFactory.class), tills,
        carts, serviceRegistry.get(PricingApi.class), new FindOrderToPayOperation(customerOrderRepository),
        new LoadOrderLinesOperation(customerOrderRepository), new HoldChangeOperation(customerOrderRepository, audit),
        new LoadPosOptionsOperation(sessionRepository), new LoadLinesToCopyOperation(customerOrderRepository), clock);
    PosCheckoutService checkout = new PosCheckoutService(serviceRegistry.get(UnitOfWorkFactory.class), tills, carts,
        serviceRegistry.get(SalesApi.class), serviceRegistry.get(GeneralLedgerApi.class),
        serviceRegistry.get(DocumentNumbers.class), serviceRegistry.get(Idempotency.class), clock,
        new FindTenderOperation(checkoutRepository), new LoadPaymentsOperation(checkoutRepository),
        new RecordPaymentOperation(checkoutRepository, audit), new VoidPaymentOperation(checkoutRepository, audit),
        new LoadCompletionOperation(checkoutRepository), new LoadSessionAccountsOperation(sessionRepository),
        new CompleteCartOperation(checkoutRepository, audit), approvals,
        new LoadReturnOriginalsOperation(returnRepository), new LoadKeptByTenderOperation(returnRepository),
        serviceRegistry.get(CustomersApi.class),
        new LoadCartOrderOperation(customerOrderRepository),
        new InsertCustomerOrderOperation(customerOrderRepository, audit),
        new InsertCustomerOrderLinesOperation(customerOrderRepository),
        new FindOrderToPayOperation(customerOrderRepository), new AddDepositOperation(customerOrderRepository, audit),
        pickups, new LoadOrderLinesOperation(customerOrderRepository),
        new RecordFulfilmentOperation(customerOrderRepository, audit), changes,
        new LoadChangeOperation(customerOrderRepository),
        new RecordCancellationOperation(customerOrderRepository, audit),
        new CompleteCustomerOrderOperation(customerOrderRepository, audit),
        new AddCustomerOrderLinesOperation(customerOrderRepository, audit), cardTerminal(),
        new SettleCardPaymentOperation(checkoutRepository, audit));
    PosCatalogService catalog = new PosCatalogService(serviceRegistry.get(UnitOfWorkFactory.class), tills,
        serviceRegistry.get(ItemsApi.class), serviceRegistry.get(PricingApi.class),
        serviceRegistry.get(CompanyApi.class), clock);
    new PosCartController(carts, checkout, catalog, pickups, changes, serviceRegistry.get(PermissionChecker.class))
        .register(routes);

    registerTransactions(routes, serviceRegistry, activeCart, transaction);

    // receipts and the electronic journal (§33.14); the prints read-only in the back office
    PosReceiptService receipts = new PosReceiptService(serviceRegistry.get(UnitOfWorkFactory.class), tills,
        serviceRegistry.get(StaffApi.class), serviceRegistry.get(CompanyHeaders.class),
        serviceRegistry.get(Messages.class), approvals,
        serviceRegistry.get(Idempotency.class), clock, new LoadReceiptOperation(receiptRepository),
        new LoadPaymentsOperation(checkoutRepository), new RecordReceiptPrintOperation(receiptRepository, audit),
        new FindReceiptPrintOperation(receiptRepository), new SearchJournalOperation(receiptRepository));
    new PosReceiptController(receipts, serviceRegistry.get(PermissionChecker.class)).register(routes);
    // the receipts a return starts from, and a post-void of one (§33.10)
    new PosReturnController(carts, new PosReturnService(serviceRegistry.get(UnitOfWorkFactory.class), tills,
        serviceRegistry.get(SalesApi.class), new SearchReceiptsOperation(returnRepository),
        new FindReceiptForReturnOperation(returnRepository), new FindReturnDaysOperation(returnRepository)),
        serviceRegistry.get(PermissionChecker.class)).register(routes);
    entities.register(routes, RECEIPT_PRINTS_PATH, PosReceiptPrint.DEF, TRANSACTION, Action.READ);

    // customer orders (§33.15 step 9d1): taken at the till, read-only in the back office
    entities.register(routes, CUSTOMER_ORDERS_PATH, PosCustomerOrder.DEF, CUSTOMER_ORDER, Action.READ);
    entities.layout(PosCustomerOrder.DEF, RecordLayout.of(PosCustomerOrder.DEF)
        .section("general", 2, PosCustomerOrder.ORDER_NO, PosCustomerOrder.STATUS, PosCustomerOrder.CUSTOMER_ID,
            PosCustomerOrder.STORE_ID, PosCustomerOrder.ORDER_DATE, PosCustomerOrder.TRANSACTION_ID,
            PosCustomerOrder.TAKEN_BY_EMPLOYEE_ID, PosCustomerOrder.SALES_STAFF_ID, PosCustomerOrder.NOTE)
        .section("fulfillment", 2, PosCustomerOrder.FULFILLMENT, PosCustomerOrder.REQUESTED_DATE,
            PosCustomerOrder.DELIVERY_ADDRESS_LINE1, PosCustomerOrder.DELIVERY_ADDRESS_LINE2,
            PosCustomerOrder.DELIVERY_CITY, PosCustomerOrder.DELIVERY_PROVINCE_CODE,
            PosCustomerOrder.DELIVERY_POSTAL_CODE, PosCustomerOrder.DELIVERY_COUNTRY_CODE)
        .section("tax", 2, PosCustomerOrder.PLACE_OF_SUPPLY, PosCustomerOrder.TAX_EXEMPTION_CODE,
            PosCustomerOrder.TAX_EXEMPTION_NUMBER, PosCustomerOrder.TAX_EXEMPTION_HOLDER)
        .section("discount", 2, PosCustomerOrder.DISCOUNT_PERCENT, PosCustomerOrder.DISCOUNT_AMOUNT,
            PosCustomerOrder.DISCOUNT_REASON_CODE)
        .section("totals", 2, PosCustomerOrder.LINE_DISCOUNT_TOTAL, PosCustomerOrder.ORDER_DISCOUNT_TOTAL,
            PosCustomerOrder.SUBTOTAL, PosCustomerOrder.GST_AMOUNT, PosCustomerOrder.HST_AMOUNT,
            PosCustomerOrder.QST_AMOUNT, PosCustomerOrder.PST_AMOUNT, PosCustomerOrder.TAX_TOTAL,
            PosCustomerOrder.TOTAL, PosCustomerOrder.DEPOSIT_TOTAL, PosCustomerOrder.DEPOSIT_APPLIED,
            PosCustomerOrder.CANCELLED_TOTAL, PosCustomerOrder.DEPOSIT_REFUNDED));
    entities.register(routes, CUSTOMER_ORDER_LINES_PATH, PosCustomerOrderLine.DEF, CUSTOMER_ORDER, Action.READ);

    // done customer orders (§33.15 step 9f1): moved with their lines, read-only
    entities.register(routes, POSTED_CUSTOMER_ORDERS_PATH, PostedCustomerOrder.DEF, CUSTOMER_ORDER, Action.READ);
    entities.layout(PostedCustomerOrder.DEF, RecordLayout.of(PostedCustomerOrder.DEF)
        .section("general", 2, PostedCustomerOrder.ORDER_NO, PostedCustomerOrder.STATUS,
            PostedCustomerOrder.CUSTOMER_ID, PostedCustomerOrder.STORE_ID, PostedCustomerOrder.ORDER_DATE,
            PostedCustomerOrder.TRANSACTION_ID, PostedCustomerOrder.TAKEN_BY_EMPLOYEE_ID,
            PostedCustomerOrder.SALES_STAFF_ID, PostedCustomerOrder.NOTE, PostedCustomerOrder.COMPLETED_AT,
            PostedCustomerOrder.COMPLETED_BY)
        .section("fulfillment", 2, PostedCustomerOrder.FULFILLMENT, PostedCustomerOrder.REQUESTED_DATE,
            PostedCustomerOrder.DELIVERY_ADDRESS_LINE1, PostedCustomerOrder.DELIVERY_ADDRESS_LINE2,
            PostedCustomerOrder.DELIVERY_CITY, PostedCustomerOrder.DELIVERY_PROVINCE_CODE,
            PostedCustomerOrder.DELIVERY_POSTAL_CODE, PostedCustomerOrder.DELIVERY_COUNTRY_CODE)
        .section("tax", 2, PostedCustomerOrder.PLACE_OF_SUPPLY, PostedCustomerOrder.TAX_EXEMPTION_CODE,
            PostedCustomerOrder.TAX_EXEMPTION_NUMBER, PostedCustomerOrder.TAX_EXEMPTION_HOLDER)
        .section("discount", 2, PostedCustomerOrder.DISCOUNT_PERCENT, PostedCustomerOrder.DISCOUNT_AMOUNT,
            PostedCustomerOrder.DISCOUNT_REASON_CODE)
        .section("totals", 2, PostedCustomerOrder.LINE_DISCOUNT_TOTAL, PostedCustomerOrder.ORDER_DISCOUNT_TOTAL,
            PostedCustomerOrder.SUBTOTAL, PostedCustomerOrder.GST_AMOUNT, PostedCustomerOrder.HST_AMOUNT,
            PostedCustomerOrder.QST_AMOUNT, PostedCustomerOrder.PST_AMOUNT, PostedCustomerOrder.TAX_TOTAL,
            PostedCustomerOrder.TOTAL, PostedCustomerOrder.DEPOSIT_TOTAL, PostedCustomerOrder.DEPOSIT_APPLIED,
            PostedCustomerOrder.CANCELLED_TOTAL, PostedCustomerOrder.DEPOSIT_REFUNDED));
    entities.register(routes, POSTED_CUSTOMER_ORDER_LINES_PATH, PostedCustomerOrderLine.DEF, CUSTOMER_ORDER,
        Action.READ);
  }

  /**
   * The carts in the back office, read-only: the live ones
   * (/pos/active-carts) and the finished transactions (/pos/transactions),
   * each a record with its FactBoxes: a cart with its lines, products and
   * payments in one table, a transaction with its payments. Both tables are
   * lists too.
   */
  private static void registerTransactions(Routes routes, ServiceRegistry serviceRegistry, Document activeCart,
      Document transaction) {
    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);
    DocumentEndpoints documents = serviceRegistry.get(DocumentEndpoints.class);

    documents.registerReadOnly(routes, CARTS_PATH, activeCart, TRANSACTION);
    entities.register(routes, CART_LINES_PATH, PosCartLine.DEF, TRANSACTION, Action.READ);
    entities.layout(PosCart.DEF, RecordLayout.of(PosCart.DEF)
        .section("general", 2, PosCart.STORE_ID, PosCart.REGISTER_ID, PosCart.SESSION_ID, PosCart.STATUS,
            PosCart.OPENED_BY_EMPLOYEE_ID, PosCart.CUSTOMER_ID, PosCart.SALES_STAFF_ID, PosCart.NOTE)
        .section("quote", 2, PosCart.IS_QUOTE, PosCart.QUOTE_NO, PosCart.QUOTED_ON, PosCart.QUOTED_AT,
            PosCart.QUOTED_BY_EMPLOYEE_ID)
        .section("order", 2, PosCart.IS_ORDER, PosCart.FULFILLMENT, PosCart.REQUESTED_DATE,
            PosCart.DELIVERY_ADDRESS_LINE1, PosCart.DELIVERY_ADDRESS_LINE2, PosCart.DELIVERY_CITY,
            PosCart.DELIVERY_PROVINCE_CODE, PosCart.DELIVERY_POSTAL_CODE, PosCart.DELIVERY_COUNTRY_CODE,
            PosCart.DEPOSIT_ORDER_ID, PosCart.ORDER_PAYMENT, PosCart.PICKUP_ORDER_ID, PosCart.PICKUP_TOTAL,
            PosCart.DEPOSIT_APPLIED, PosCart.CHANGE_ORDER_ID, PosCart.CHANGE_REASON_CODE,
            PosCart.CHANGE_APPROVED_BY_EMPLOYEE_ID, PosCart.CANCELLED_TOTAL, PosCart.DEPOSIT_REFUND,
            PosCart.TRANSFER_ORDER_ID, PosCart.TRANSFER_AMOUNT)
        .section("discount", 2, PosCart.DISCOUNT_PERCENT, PosCart.DISCOUNT_AMOUNT, PosCart.DISCOUNT_REASON_CODE,
            PosCart.DISCOUNT_APPROVED_BY_EMPLOYEE_ID)
        .section("status", 2, PosCart.SUSPENDED_AT, PosCart.SUSPENDED_BY_EMPLOYEE_ID, PosCart.POST_VOID_OF_ID,
            PosCart.POST_VOID_REASON_CODE, PosCart.POST_VOID_APPROVED_BY_EMPLOYEE_ID)
        .promoted(PosCart.STATUS, PosCart.REGISTER_ID, PosCart.CUSTOMER_ID)
        .collection(PosCart.LINES_REL, c -> c
            .columns(PosCartLine.LINE_KIND, PosCartLine.PRODUCT_ID, PosCartLine.DESCRIPTION, PosCartLine.QUANTITY,
                PosCartLine.UNIT_OF_MEASURE_ID, PosCartLine.LIST_PRICE, PosCartLine.UNIT_PRICE,
                PosCartLine.DISCOUNT_PERCENT, PosCartLine.DISCOUNT_AMOUNT, PosCartLine.ORDER_DISCOUNT_AMOUNT,
                PosCartLine.LINE_AMOUNT, PosCartLine.TAX_AMOUNT, PosCartLine.PAYMENT_AMOUNT,
                PosCartLine.PAYMENT_STATUS, PosCartLine.PAYMENT_REFERENCE, PosCartLine.CARD_LAST4,
                PosCartLine.TAKEN_BY_EMPLOYEE_ID, PosCartLine.SALES_STAFF_ID, PosCartLine.APPROVED_BY_EMPLOYEE_ID)
            .footerSum(PosCartLine.LINE_AMOUNT, PosCartLine.TAX_AMOUNT))
        .summary(PosCart.LINE_DISCOUNT_TOTAL, PosCart.ORDER_DISCOUNT_TOTAL, PosCart.SUBTOTAL, PosCart.GST_AMOUNT,
            PosCart.HST_AMOUNT, PosCart.QST_AMOUNT, PosCart.PST_AMOUNT, PosCart.TAX_TOTAL, PosCart.TOTAL));
    customerFactBoxes(entities, PosCart.DEF, PosCart.CUSTOMER_ID);

    documents.registerReadOnly(routes, TRANSACTIONS_PATH, transaction, TRANSACTION);
    entities.register(routes, PAYMENTS_PATH, PosPayment.DEF, TRANSACTION, Action.READ);
    entities.layout(PosTransaction.DEF, RecordLayout.of(PosTransaction.DEF)
        .section("general", 2, PosTransaction.STORE_ID, PosTransaction.REGISTER_ID, PosTransaction.SESSION_ID,
            PosTransaction.STATUS, PosTransaction.OPENED_BY_EMPLOYEE_ID, PosTransaction.CUSTOMER_ID,
            PosTransaction.SALES_STAFF_ID, PosTransaction.NOTE)
        .section("completion", 2, PosTransaction.RECEIPT_NO, PosTransaction.BUSINESS_DATE,
            PosTransaction.COMPLETED_AT, PosTransaction.COMPLETED_BY_EMPLOYEE_ID, PosTransaction.INVOICED_CUSTOMER_ID,
            PosTransaction.INVOICE_ID, PosTransaction.JOURNAL_ENTRY_ID, PosTransaction.REGISTER_ENTRY_ID)
        .section("payment", 2, PosTransaction.PAID_AMOUNT, PosTransaction.CHANGE_GIVEN,
            PosTransaction.CASH_ROUNDING, PosTransaction.ON_ACCOUNT_AMOUNT, PosTransaction.ACCOUNT_DUE_DATE,
            PosTransaction.ACCOUNT_PAYMENT)
        .section("status", 2, PosTransaction.VOIDED_AT, PosTransaction.VOIDED_BY_EMPLOYEE_ID,
            PosTransaction.VOID_REASON_CODE, PosTransaction.VOID_NOTE, PosTransaction.VOID_APPROVED_BY_EMPLOYEE_ID,
            PosTransaction.POST_VOID_OF_ID, PosTransaction.POST_VOID_REASON_CODE,
            PosTransaction.POST_VOID_APPROVED_BY_EMPLOYEE_ID, PosTransaction.SUSPENDED_AT,
            PosTransaction.SUSPENDED_BY_EMPLOYEE_ID)
        .section("quote", 2, PosTransaction.IS_QUOTE, PosTransaction.QUOTE_NO, PosTransaction.QUOTED_ON,
            PosTransaction.QUOTED_AT, PosTransaction.QUOTED_BY_EMPLOYEE_ID)
        .section("order", 2, PosTransaction.IS_ORDER, PosTransaction.CUSTOMER_ORDER_ID, PosTransaction.FULFILLMENT,
            PosTransaction.REQUESTED_DATE, PosTransaction.DELIVERY_ADDRESS_LINE1,
            PosTransaction.DELIVERY_ADDRESS_LINE2, PosTransaction.DELIVERY_CITY, PosTransaction.DELIVERY_PROVINCE_CODE,
            PosTransaction.DELIVERY_POSTAL_CODE, PosTransaction.DELIVERY_COUNTRY_CODE,
            PosTransaction.DEPOSIT_ORDER_ID, PosTransaction.ORDER_PAYMENT, PosTransaction.DEPOSIT_AMOUNT,
            PosTransaction.DEPOSIT_APPROVED_BY_EMPLOYEE_ID, PosTransaction.PICKUP_ORDER_ID,
            PosTransaction.PICKUP_TOTAL, PosTransaction.DEPOSIT_APPLIED, PosTransaction.CHANGE_ORDER_ID,
            PosTransaction.CHANGE_REASON_CODE, PosTransaction.CHANGE_APPROVED_BY_EMPLOYEE_ID,
            PosTransaction.CANCELLED_TOTAL, PosTransaction.DEPOSIT_REFUND, PosTransaction.TRANSFER_ORDER_ID,
            PosTransaction.TRANSFER_AMOUNT)
        .section("discount", 2, PosTransaction.DISCOUNT_PERCENT, PosTransaction.DISCOUNT_AMOUNT,
            PosTransaction.DISCOUNT_REASON_CODE, PosTransaction.DISCOUNT_APPROVED_BY_EMPLOYEE_ID)
        .promoted(PosTransaction.RECEIPT_NO, PosTransaction.STATUS, PosTransaction.BUSINESS_DATE,
            PosTransaction.INVOICED_CUSTOMER_ID)
        .collection(PosTransaction.PAYMENTS_REL, c -> c
            .columns(PosPayment.PAYMENT_NO, PosPayment.TENDER_TYPE_ID, PosPayment.AMOUNT, PosPayment.STATUS,
                PosPayment.REFERENCE, PosPayment.BANK, PosPayment.CARD_LAST4, PosPayment.EMPLOYEE_ID,
                PosPayment.APPROVED_BY_EMPLOYEE_ID, PosPayment.VOIDED_AT, PosPayment.VOIDED_BY_EMPLOYEE_ID))
        .summary(PosTransaction.LINE_DISCOUNT_TOTAL, PosTransaction.ORDER_DISCOUNT_TOTAL, PosTransaction.SUBTOTAL,
            PosTransaction.GST_AMOUNT, PosTransaction.HST_AMOUNT, PosTransaction.QST_AMOUNT,
            PosTransaction.PST_AMOUNT, PosTransaction.TAX_TOTAL, PosTransaction.TOTAL,
            PosTransaction.RETURNED_TOTAL, PosTransaction.ADJUSTED_TOTAL));
    customerFactBoxes(entities, PosTransaction.DEF, PosTransaction.INVOICED_CUSTOMER_ID);
    // what it links: its invoice's lines, and every document and entry it made (its sales register entry's)
    entities.factbox(PosTransaction.DEF, FactBox.list("products", Link.toList(PostedSalesInvoiceLine.DEF.name())
        .where(PostedSalesInvoiceLine.INVOICE_ID.name(), Operator.EQUALS, Link.row(PosTransaction.INVOICE_ID.name())))
        .columns(PostedSalesInvoiceLine.PRODUCT_ID.name(), PostedSalesInvoiceLine.DESCRIPTION.name(),
            PostedSalesInvoiceLine.QUANTITY.name(), PostedSalesInvoiceLine.LINE_AMOUNT.name()).limit(10));
    entities.factbox(PosTransaction.DEF, FactBox.list("documents", Link.toList(SalesRegisterLink.DEF.name())
        .where(SalesRegisterLink.ENTRY_ID.name(), Operator.EQUALS,
            Link.row(PosTransaction.REGISTER_ENTRY_ID.name())))
        .columns(SalesRegisterLink.KIND.name(), SalesRegisterLink.TARGET_NO.name()).limit(10));
    entities.factbox(PosTransaction.DEF, FactBox.list("receiptPrints", Link.toList(PosReceiptPrint.DEF.name())
        .where(PosReceiptPrint.TRANSACTION_ID.name(), Operator.EQUALS, Link.row("id")))
        .columns(PosReceiptPrint.PRINT_NO.name(), PosReceiptPrint.KIND.name(), PosReceiptPrint.IS_COPY.name(),
            "createdAt"));
    // the tenders' entries open their transaction (§23.15 C12)
    entities.source(PosTransaction.DEF, CheckoutJournal.SOURCE);
    // a finished one keeps its cart's history: same id, moved (§35.9)
    entities.historyAlso(PosTransaction.DEF, PosCart.DEF);
    entities.historyAlso(PosPayment.DEF, PosCartLine.DEF);
    // a cart open before V47 began its history as a transaction
    entities.historyAlso(PosCart.DEF, PosTransaction.DEF);

    // the reason pickers of the till's discounts and overrides (§32.5): enabled codes of their kind
    reasonLookup(entities, PosCart.DEF, PosCart.DISCOUNT_REASON_CODE, ReasonKind.DISCOUNT);
    reasonLookup(entities, PosTransaction.DEF, PosTransaction.DISCOUNT_REASON_CODE, ReasonKind.DISCOUNT);
    // the cart's exemption picks among the enabled tax exemption types (§19.7)
    entities.lookup(PosCart.DEF, PosCart.TAX_EXEMPTION_CODE, () -> TaxExemptionType.DEF,
        TaxExemptionType.CODE.name(), Map.of());
    entities.lookup(PosTransaction.DEF, PosTransaction.TAX_EXEMPTION_CODE, () -> TaxExemptionType.DEF,
        TaxExemptionType.CODE.name(), Map.of());
    reasonLookup(entities, PosCartLine.DEF, PosCartLine.DISCOUNT_REASON_CODE, ReasonKind.DISCOUNT);
    reasonLookup(entities, PosCartLine.DEF, PosCartLine.PRICE_OVERRIDE_REASON_CODE, ReasonKind.PRICE_OVERRIDE);
    reasonLookup(entities, PosCartLine.DEF, PosCartLine.PRICE_DATE_REASON_CODE, ReasonKind.PAST_PRICE);
  }

  /** The customer's balance and sales beside the record, as beside an invoice. */
  private static void customerFactBoxes(EntityEndpoints entities, EntityDefinition<?> entity, Field<?, ?> customer) {
    entities.factbox(entity, FactBox.report("customerBalance", Link.toReport("salesCustomerBalance")
        .param("customerId", Link.row(customer.name()))));
    entities.factbox(entity, FactBox.report("customerStatistics", Link.toReport("salesCustomerStatistics")
        .param("customerId", Link.row(customer.name()))));
  }

  /** The codes of that kind; /meta keeps the picker to enabled ones, as for every lookup. */
  private static <E> void reasonLookup(EntityEndpoints entities, EntityDefinition<E> entity,
      Field<E, String> field, ReasonKind kind) {
    entities.lookup(entity, field, () -> ReasonCode.DEF, ReasonCode.CODE.name(),
        Map.of(ReasonCode.KIND.name(), kind.name()));
  }
}
