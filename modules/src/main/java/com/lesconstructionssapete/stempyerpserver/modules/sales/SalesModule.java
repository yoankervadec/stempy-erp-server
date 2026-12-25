package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.time.Clock;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.ReasonCode;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ApplyCreditOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ApplyLedgerEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ApplyDepositsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.AddOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.CancelOrderLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadOpenDepositsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindPaymentMethodOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.InsertPaymentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LockPaymentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.MarkPaymentPostedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.MarkPaymentReversedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.UnapplyLedgerOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindLedgerEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.InsertSaleDraftOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordLedgerEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.CheckCustomerInvoicesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindDefaultLocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindDefaultPaymentDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindCompanyLanguageOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadBalancesAtOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadOpenAtOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadStatementOperation;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCustomerBalanceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindInvoiceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindSetupIdOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCommissionReportOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.InsertCreditDraftOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.InvoicesOfLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCreditOriginalsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCreditedLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCustomerActivityOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadInvoiceForPostingOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadPostedInvoiceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordRegisterEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadLineCommissionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadPostingSetupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadExemptSalesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadSalesStatisticsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.MarkInvoicePostedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ReassignSalesStaffOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordCommissionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordLineStockOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxExemptionType;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.CurrencyResolver;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.CheckOrderPostedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.CompleteOrderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.PlaceOrderOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadOrderDemandOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LockOrderForPostingOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.MarkOrderLinesPostedOperation;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.Mode;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.Idempotency;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentType;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentTypes;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.UserDirectory;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.EntitySetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.Cue;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Sales (docs/ARCHITECTURE.md §28): draft invoices at /sales/invoices, on the
 * document routes and POST /sales/invoices/{id}/post (the "post" action, also
 * on selected drafts at POST /sales/invoices/post/bulk); posted ones, moved to
 * their own tables, read-only at /sales/posted-invoices (§28.12); the sales
 * register at /sales/register; and the posting setup at /sales/setup, a
 * document whose lines are the revenue accounts per product category. It
 * publishes SalesApi (the register's writes) and uses the customers, items,
 * tax, company, gl, inventory, pricing and staff modules' APIs.
 */
public class SalesModule implements ERPModule {

  static final String SETUP = "sales.setup";
  public static final String SETUP_PATH = "/sales/setup";
  static final String INVOICE = "sales.invoice";
  public static final String INVOICES_PATH = "/sales/invoices";
  public static final String POSTED_INVOICES_PATH = "/sales/posted-invoices";
  public static final String POSTED_INVOICE_LINES_PATH = "/sales/posted-invoice-lines";
  public static final String REGISTER_LINKS_PATH = "/sales/register-links";
  static final String ORDER = "sales.salesOrder";
  public static final String ORDERS_PATH = "/sales/orders";
  public static final String POSTED_ORDERS_PATH = "/sales/posted-orders";
  static final String REGISTER = "sales.register";
  public static final String REGISTER_PATH = "/sales/register";
  static final String LEDGER = "sales.customerLedger";
  public static final String LEDGER_PATH = "/sales/customer-ledger";
  public static final String APPLICATIONS_PATH = "/sales/customer-ledger-applications";
  static final String PAYMENT = "sales.payment";
  public static final String PAYMENTS_PATH = "/sales/payments";
  static final String PAYMENT_METHOD = "sales.paymentMethod";
  public static final String PAYMENT_METHODS_PATH = "/sales/payment-methods";

  /** Offered on a draft to holders of sales.invoice.post; the confirmation names the total. */
  static final ResourceAction POST = ResourceAction.onRecord("post").post("/post")
      .permission(SalesPostingService.POST_PERMISSION).confirm()
      .when(row -> !SalesInvoiceService.posted(row));

  private final SalesRepository repository = new SalesRepository();
  private final CommissionRepository commissionRepository = new CommissionRepository();
  private final CustomerLedgerRepository ledgerRepository = new CustomerLedgerRepository();
  private final PaymentRepository paymentRepository = new PaymentRepository();
  private final SalesOrderRepository orderRepository = new SalesOrderRepository();
  private SalesPostingService posting; // built in registerServices, used by registerRoutes
  private CommissionPostingService commissions; // likewise
  private CustomerCreditService credit; // likewise
  private SalesOrderService orders; // likewise, and by registerEventHandlers
  private final Clock clock;

  public SalesModule(Clock clock) {
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "sales";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions.declareEntity(SETUP, "the sales posting setup");
    permissions.declareEntity(INVOICE, "sales invoices: drafts, and posted ones (read only)");
    permissions.declareEntity(ORDER, "back-office sales orders, reserved at their location when saved");
    permissions.declareEntity(REGISTER, "the sales register: every posted sale and what it posted", Action.READ);
    permissions.declareEntity(LEDGER, "the customer ledger: what each customer owes, entry by entry", Action.READ);
    permissions.declareEntity(PAYMENT_METHOD, "payment methods (how customers pay in the back office)");
    permissions.declareEntity(PAYMENT, "payments received in the back office", Action.READ);
    permissions.declare(SalesPaymentService.POST_PERMISSION,
        "Post payments received: number them and record them in the general ledger and the customer ledger");
    permissions.declare(SalesPaymentService.REVERSE_PERMISSION,
        "Reverse posted payments (a bounced cheque, a mistake): what they paid is owed again");
    permissions.declare(SalesPaymentService.APPLY_PERMISSION,
        "Apply customer ledger entries to each other (a payment to invoices), and undo applications");
    permissions.declare(SalesOrderService.CLOSE_PERMISSION,
        "Close sales orders: what is left of them no longer goes out, and its reservations are released");
    permissions.declare(SalesOrderService.POST_PERMISSION,
        "Post sales orders: an invoice of the lines that go out, in the books, their stock gone");
    permissions.declare(SalesPostingService.POST_PERMISSION,
        "Post sales invoices: number them and record them in the general ledger");
    permissions.declare(CustomerCreditService.OVER_LIMIT_PERMISSION,
        "Post invoices past a customer's credit limit, or to a customer who doesn't buy on account");
    permissions.declare(CommissionService.READ, "See commission entries and the commissions report");
    permissions.declare(CommissionService.REASSIGN,
        "Move a posted invoice's lines to another sales staff member, and their commissions with them");
  }

  /**
   * SalesApi, the sales register's writes (§28.12). A customer with invoices
   * can't be deleted (§28.9): disabled, it keeps its history.
   */
  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    InventoryApi inventory = serviceRegistry.get(InventoryApi.class);
    var recordEntry = new RecordRegisterEntryOperation(new RegisterRepository());
    var recordLedgerEntry = new RecordLedgerEntryOperation(ledgerRepository);
    credit = new CustomerCreditService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(PermissionChecker.class), serviceRegistry.get(CustomersApi.class),
        serviceRegistry.get(CompanyApi.class), new LoadCustomerBalanceOperation(ledgerRepository),
        new FindDefaultPaymentDaysOperation(repository));
    commissions = new CommissionPostingService(serviceRegistry.get(StaffApi.class),
        new RecordCommissionsOperation(commissionRepository));
    posting = new SalesPostingService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(PermissionChecker.class), serviceRegistry.get(CustomersApi.class),
        serviceRegistry.get(ItemsApi.class), serviceRegistry.get(TaxApi.class), serviceRegistry.get(CompanyApi.class),
        serviceRegistry.get(CurrencyResolver.class), serviceRegistry.get(GeneralLedgerApi.class),
        serviceRegistry.get(DocumentNumbers.class), serviceRegistry.get(EventBus.class), clock,
        new LoadInvoiceForPostingOperation(repository), new LoadPostingSetupOperation(repository),
        new MarkInvoicePostedOperation(repository, serviceRegistry.get(AuditLog.class)),
        new FindInvoiceOperation(repository), new ApplyCreditOperation(repository, serviceRegistry.get(AuditLog.class)),
        commissions, new SalesStockService(inventory, new LoadCreditedLinesOperation(repository),
            new RecordLineStockOperation(repository)), inventory, recordEntry, recordLedgerEntry,
        new FindLedgerEntryOperation(ledgerRepository), new InsertSaleDraftOperation(repository),
        new LoadCreditOriginalsOperation(repository), new LoadCreditedLinesOperation(repository),
        new InsertCreditDraftOperation(repository), new InvoicesOfLinesOperation(repository), credit,
        new ApplyDepositsOperation(ledgerRepository), new LoadOpenDepositsOperation(ledgerRepository));
    orders = new SalesOrderService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(PermissionChecker.class), serviceRegistry.get(CustomersApi.class),
        serviceRegistry.get(ItemsApi.class), serviceRegistry.get(PricingApi.class), serviceRegistry.get(TaxApi.class),
        serviceRegistry.get(CompanyApi.class), new FindInvoiceOperation(repository),
        serviceRegistry.get(StaffApi.class), inventory, new FindDefaultLocationOperation(repository),
        new FindDefaultPaymentDaysOperation(repository), new LoadCreditedLinesOperation(repository),
        new LoadCreditOriginalsOperation(repository), serviceRegistry.get(DocumentNumbers.class),
        new LoadOrderDemandOperation(orderRepository), serviceRegistry.get(CurrencyResolver.class), posting,
        new LockOrderForPostingOperation(orderRepository),
        new MarkOrderLinesPostedOperation(orderRepository, serviceRegistry.get(AuditLog.class)),
        new CheckOrderPostedOperation(orderRepository),
        new CompleteOrderOperation(orderRepository, serviceRegistry.get(AuditLog.class)),
        new PlaceOrderOperation(orderRepository, serviceRegistry.get(AuditLog.class)),
        new CancelOrderLinesOperation(orderRepository, serviceRegistry.get(AuditLog.class)),
        new AddOrderLinesOperation(orderRepository, serviceRegistry.get(AuditLog.class)),
        serviceRegistry.get(EventBus.class), clock);
    serviceRegistry.register(SalesApi.class, new SalesApiService(recordEntry, posting, recordLedgerEntry, credit,
        new LoadPostingSetupOperation(repository), new ApplyLedgerEntryOperation(ledgerRepository), clock, orders,
        new ApplyDepositsOperation(ledgerRepository)));
    var hasInvoices = new CheckCustomerInvoicesOperation(repository);
    serviceRegistry.get(CustomersApi.class).addUsageCheck((uow, companyId, customerId) ->
        hasInvoices.execute(uow, new CheckCustomerInvoicesOperation.Input(companyId, customerId)));
  }

  @Override
  public void registerDocumentTypes(DocumentTypes documentTypes) {
    documentTypes.register(DocumentType.of(SalesPostingService.DOCUMENT_TYPE, "Sales invoices")
        .withGaplessSeries("INV", "INV-{SEQ:6}"));
    documentTypes.register(DocumentType.of(SalesPostingService.CREDIT_NOTE_TYPE, "Sales credit notes")
        .withGaplessSeries("CN", "CN-{SEQ:6}"));
    documentTypes.register(DocumentType.of(SalesPaymentService.DOCUMENT_TYPE, "Customer payments")
        .withGaplessSeries("PAY", "PAY-{SEQ:6}"));
    documentTypes.register(DocumentType.of(SalesOrderService.DOCUMENT_TYPE, "Sales orders")
        .withDefaultSeries("SO", "SO-{SEQ:6}", Mode.GAPS_ALLOWED));
  }

  /** A sales order's reservations follow each save and delete, in its transaction (§30.5). */
  @Override
  public void registerEventHandlers(EventBus eventBus, ServiceRegistry serviceRegistry) {
    eventBus.subscribe(EntityChanged.class, EntityChanged.on(SalesOrder.DEF, orders::onChange));
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(SalesSetup.class, SalesCategoryAccount.class, SalesInvoice.class,
        SalesInvoiceLine.class, PostedSalesInvoice.class, PostedSalesInvoiceLine.class, CommissionEntry.class,
        SalesRegisterEntry.class, SalesRegisterLink.class, CustomerLedgerEntry.class, CustomerLedgerApplication.class,
        PaymentMethod.class, SalesPayment.class, SalesOrder.class, SalesOrderLine.class, PostedSalesOrder.class,
        PostedSalesOrderLine.class);
  }

  /**
   * A profile's sales-setup.json (the setup document, its category lines
   * included) and payment-methods.json.
   */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);
    DocumentEndpoints documents = serviceRegistry.get(DocumentEndpoints.class);
    steps.register(EntitySetupStep.onePerCompany("sales-setup", SalesSetup.DEF, entities, documents))
        .register(new EntitySetupStep("payment-methods", PaymentMethod.DEF, entities, documents));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    DocumentEndpoints documents = serviceRegistry.get(DocumentEndpoints.class);
    EntityEndpoints entities = serviceRegistry.get(EntityEndpoints.class);
    CustomersApi customers = serviceRegistry.get(CustomersApi.class);
    ItemsApi items = serviceRegistry.get(ItemsApi.class);
    TaxApi taxes = serviceRegistry.get(TaxApi.class);
    CompanyApi company = serviceRegistry.get(CompanyApi.class);
    GeneralLedgerApi generalLedger = serviceRegistry.get(GeneralLedgerApi.class);
    UnitOfWorkFactory uowFactory = serviceRegistry.get(UnitOfWorkFactory.class);
    PermissionChecker permissions = serviceRegistry.get(PermissionChecker.class);
    AuditLog audit = serviceRegistry.get(AuditLog.class);
    var findInvoice = new FindInvoiceOperation(repository);
    StaffApi staff = serviceRegistry.get(StaffApi.class);
    InventoryApi inventory = serviceRegistry.get(InventoryApi.class);
    Document invoices = Document.of(SalesInvoice.DEF)
        .collection(SalesInvoice.LINES_REL)
        .rules(new SalesInvoiceService(customers, items, serviceRegistry.get(PricingApi.class), taxes, company,
            findInvoice, staff, inventory, new FindDefaultLocationOperation(repository),
            new FindDefaultPaymentDaysOperation(repository),
            new LoadCreditedLinesOperation(repository), new LoadCreditOriginalsOperation(repository)));
    documents.register(routes, INVOICES_PATH, invoices, INVOICE);
    // back-office sales orders (§33.8): priced as invoices, reserved when saved
    Document orderDocument = Document.of(SalesOrder.DEF).collection(SalesOrder.LINES_REL).rules(orders);
    documents.register(routes, ORDERS_PATH, orderDocument, ORDER);
    // done orders (§35.9): read only, their history holds the active order's
    Document postedOrders = Document.of(PostedSalesOrder.DEF).collection(PostedSalesOrder.LINES_REL);
    entities.historyAlso(PostedSalesOrder.DEF, SalesOrder.DEF);
    documents.registerReadOnly(routes, POSTED_ORDERS_PATH, postedOrders, ORDER);
    new SalesOrderController(orders, entities, documents, orderDocument, postedOrders).register(routes);
    // posted invoices and credit notes (§28.12): their own tables, read only but for their record actions; a
    // posted one's history holds its draft's
    Document posted = Document.of(PostedSalesInvoice.DEF).collection(PostedSalesInvoice.LINES_REL);
    entities.historyAlso(PostedSalesInvoice.DEF, SalesInvoice.DEF);
    documents.registerReadOnly(routes, POSTED_INVOICES_PATH, posted, INVOICE);
    entities.register(routes, POSTED_INVOICE_LINES_PATH, PostedSalesInvoiceLine.DEF, INVOICE, Action.READ);
    // the sales register (§28.12): each entry with what it posted
    documents.registerReadOnly(routes, REGISTER_PATH,
        Document.of(SalesRegisterEntry.DEF).collection(SalesRegisterEntry.LINKS_REL), REGISTER);
    entities.register(routes, REGISTER_LINKS_PATH, SalesRegisterLink.DEF, REGISTER, Action.READ);

    // the customer ledger (§33.6): read-only, written by posting and by the POS's payments
    entities.register(routes, LEDGER_PATH, CustomerLedgerEntry.DEF, LEDGER, Action.READ);

    // posted invoices and credit notes posted journal entries of these types (§23.15 C12): a Navigate on each,
    // and an entry's source number opens it
    entities.source(PostedSalesInvoice.DEF, SalesPostingService.DOCUMENT_TYPE,
        SalesPostingService.CREDIT_NOTE_TYPE);
    // the Role Center's sales cues (§23.15 D15), for whoever can read invoices
    entities.cue(Cue.of("salesDraftInvoices", invoicesOf(InvoiceKind.INVOICE)
        .where(SalesInvoice.STATUS.name(), Operator.EQUALS, Link.value(InvoiceStatus.DRAFT.name()))));
    entities.cue(Cue.of("salesDraftCreditNotes", invoicesOf(InvoiceKind.CREDIT_NOTE)
        .where(SalesInvoice.STATUS.name(), Operator.EQUALS, Link.value(InvoiceStatus.DRAFT.name()))));
    entities.cue(Cue.of("salesInvoicesThisMonth", Link.toList(PostedSalesInvoice.DEF.name())
        .where(PostedSalesInvoice.KIND.name(), Operator.EQUALS, Link.value(InvoiceKind.INVOICE.name()))
        .where(PostedSalesInvoice.STATUS.name(), Operator.EQUALS, Link.value(InvoiceStatus.POSTED.name()))
        .where(PostedSalesInvoice.INVOICE_DATE.name(), Operator.GREATER_THAN_OR_EQUALS, Link.startOfMonth())));
    // posting (§28.5): the action, POST /sales/invoices/{id}/post answering with the posted invoice, and on
    // selected drafts POST /sales/invoices/post/bulk (§23.15 B8)
    documents.posting(routes, INVOICES_PATH, invoices, POST, posting::post, posted);
    // what each line of a posted invoice may still be credited (§28.7): a credit note line's creditedLineId
    new CreditableLinesController(posting).register(routes);
    // statistics in the base currency, FactBoxes, the Role Center's sales KPI (§23.15 D16)
    new SalesStatisticsController(new SalesStatisticsService(uowFactory, permissions, company,
        new LoadSalesStatisticsOperation(repository), new LoadCustomerActivityOperation(repository)), entities)
        .register(routes);
    // the exempt sales report (§19.7)
    new TaxExemptionReportController(new TaxExemptionReportService(uowFactory, permissions, company,
        new LoadExemptSalesOperation(repository)), entities).register(routes);
    // a customer's balance against their credit limit (§33.15 step 7): a report and FactBoxes
    new CustomerBalanceController(credit, entities).register(routes);
    // customer statements and the ageing, as reports and statement PDFs (§33.15 step 7b2)
    Messages messages = serviceRegistry.get(Messages.class);
    new CustomerStatementController(new CustomerStatementService(uowFactory, permissions, customers, company,
        messages, new LoadStatementOperation(ledgerRepository), new LoadOpenAtOperation(ledgerRepository),
        new LoadBalancesAtOperation(ledgerRepository), new FindCompanyLanguageOperation(ledgerRepository)),
        entities, messages).register(routes);
    // payments in the back office, applying the customer ledger (§33.15 step 7b)
    entities.register(routes, PAYMENT_METHODS_PATH, PaymentMethod.DEF, PAYMENT_METHOD);
    entities.rules(PaymentMethod.DEF, new PaymentMethodRules(generalLedger));
    entities.layout(PaymentMethod.DEF, RecordLayout.of(PaymentMethod.DEF)
        .section("general", 2, PaymentMethod.CODE, PaymentMethod.NAME, PaymentMethod.GL_ACCOUNT_ID,
            PaymentMethod.SORT_ORDER, PaymentMethod.IS_ENABLED));
    new SalesPaymentController(new SalesPaymentService(uowFactory, permissions, customers, company, generalLedger,
        serviceRegistry.get(DocumentNumbers.class), serviceRegistry.get(Idempotency.class), clock,
        new LoadPostingSetupOperation(repository), new FindPaymentMethodOperation(paymentRepository),
        new InsertPaymentOperation(paymentRepository), new MarkPaymentPostedOperation(paymentRepository, audit),
        new LockPaymentOperation(paymentRepository), new MarkPaymentReversedOperation(paymentRepository, audit),
        new RecordLedgerEntryOperation(ledgerRepository), new ApplyLedgerEntryOperation(ledgerRepository),
        new UnapplyLedgerOperation(ledgerRepository)), entities).register(routes);
    // commission entries; reassigning a posted invoice; the reports (§33.11). Sales staff are employees and
    // their plans the staff module's (StaffApi).
    entities.register(routes, "/sales/commission-entries", CommissionEntry.DEF, "sales.commission", Action.READ);
    new CommissionController(new CommissionService(uowFactory, permissions, items, company,
        serviceRegistry.get(UserDirectory.class), clock, commissions, new LoadPostedInvoiceOperation(repository),
        new LoadLineCommissionsOperation(commissionRepository),
        new ReassignSalesStaffOperation(commissionRepository, audit),
        new LoadCommissionReportOperation(commissionRepository)), entities, documents, posted).register(routes);
    // the reason fields pick among the enabled reason codes of their kind (§32.5); SalesDiscountRules checks them
    reasonLookup(entities, SalesInvoice.DEF, SalesInvoice.DISCOUNT_REASON_CODE, ReasonKind.DISCOUNT);
    reasonLookup(entities, SalesInvoiceLine.DEF, SalesInvoiceLine.DISCOUNT_REASON_CODE, ReasonKind.DISCOUNT);
    reasonLookup(entities, SalesInvoiceLine.DEF, SalesInvoiceLine.PRICE_OVERRIDE_REASON_CODE,
        ReasonKind.PRICE_OVERRIDE);
    // the exemption picks among the enabled tax exemption types (§19.7)
    entities.lookup(SalesInvoice.DEF, SalesInvoice.TAX_EXEMPTION_CODE, () -> TaxExemptionType.DEF,
        TaxExemptionType.CODE.name(), Map.of());
    entities.lookup(PostedSalesInvoice.DEF, PostedSalesInvoice.TAX_EXEMPTION_CODE, () -> TaxExemptionType.DEF,
        TaxExemptionType.CODE.name(), Map.of());
    // printing (docs/ARCHITECTURE.md §29.4): GET {path}/{id}/pdf, invoices and credit notes alike, a draft marked
    entities.print(routes, INVOICES_PATH, SalesInvoice.DEF, INVOICE + ".read",
        new SalesInvoicePrintService(documents, invoices, customers, uowFactory));
    entities.print(routes, POSTED_INVOICES_PATH, PostedSalesInvoice.DEF, INVOICE + ".read",
        new SalesInvoicePrintService(documents, posted, customers, uowFactory));
    entities.layout(SalesInvoice.DEF, RecordLayout.of(SalesInvoice.DEF)
        .section("general", 2, SalesInvoice.KIND, SalesInvoice.CUSTOMER_ID, SalesInvoice.CREDITED_INVOICE_ID,
            SalesInvoice.CUSTOMER_REFERENCE, SalesInvoice.INVOICE_DATE, SalesInvoice.DUE_DATE,
            SalesInvoice.CURRENCY_ID, SalesInvoice.PLACE_OF_SUPPLY, SalesInvoice.LOCATION_ID,
            SalesInvoice.SALES_STAFF_ID, SalesInvoice.STATUS)
        .section("discount", 2, SalesInvoice.DISCOUNT_PERCENT, SalesInvoice.DISCOUNT_AMOUNT,
            SalesInvoice.DISCOUNT_REASON_CODE)
        .section("taxExemption", 2, SalesInvoice.TAX_EXEMPTION_CODE, SalesInvoice.TAX_EXEMPTION_NUMBER,
            SalesInvoice.TAX_EXEMPTION_HOLDER)
        .section("notes", 1, SalesInvoice.NOTES)
        // what a collapsed section still shows, and what waits behind "Show more" (§23.15 D14)
        .promoted(SalesInvoice.CUSTOMER_ID, SalesInvoice.INVOICE_DATE, SalesInvoice.STATUS)
        .additional(SalesInvoice.CUSTOMER_REFERENCE)
        .collection(SalesInvoice.LINES_REL, c -> c
            .columns(SalesInvoiceLine.PRODUCT_ID, SalesInvoiceLine.DESCRIPTION, SalesInvoiceLine.QUANTITY,
                SalesInvoiceLine.UNIT_OF_MEASURE_ID, SalesInvoiceLine.LIST_PRICE, SalesInvoiceLine.UNIT_PRICE,
                SalesInvoiceLine.PRICE_OVERRIDE_REASON_CODE, SalesInvoiceLine.DISCOUNT_PERCENT,
                SalesInvoiceLine.DISCOUNT_AMOUNT, SalesInvoiceLine.DISCOUNT_REASON_CODE,
                SalesInvoiceLine.ORDER_DISCOUNT_AMOUNT, SalesInvoiceLine.TAX_CATEGORY_CODE,
                SalesInvoiceLine.LINE_AMOUNT, SalesInvoiceLine.TAX_AMOUNT, SalesInvoiceLine.SALES_STAFF_ID,
                SalesInvoiceLine.CREDITED_LINE_ID, SalesInvoiceLine.RETURN_TO_STOCK)
            .footerSum(SalesInvoiceLine.LINE_AMOUNT, SalesInvoiceLine.TAX_AMOUNT)
            .editable())
        .summary(SalesInvoice.LINE_DISCOUNT_TOTAL, SalesInvoice.ORDER_DISCOUNT_TOTAL, SalesInvoice.SUBTOTAL,
            SalesInvoice.GST_AMOUNT, SalesInvoice.HST_AMOUNT, SalesInvoice.QST_AMOUNT,
            SalesInvoice.PST_AMOUNT, SalesInvoice.TAX_TOTAL, SalesInvoice.TOTAL));
    reasonLookup(entities, SalesOrder.DEF, SalesOrder.DISCOUNT_REASON_CODE, ReasonKind.DISCOUNT);
    reasonLookup(entities, SalesOrderLine.DEF, SalesOrderLine.DISCOUNT_REASON_CODE, ReasonKind.DISCOUNT);
    reasonLookup(entities, SalesOrderLine.DEF, SalesOrderLine.PRICE_OVERRIDE_REASON_CODE,
        ReasonKind.PRICE_OVERRIDE);
    entities.lookup(SalesOrder.DEF, SalesOrder.TAX_EXEMPTION_CODE, () -> TaxExemptionType.DEF,
        TaxExemptionType.CODE.name(), Map.of());
    entities.layout(SalesOrder.DEF, RecordLayout.of(SalesOrder.DEF)
        .section("general", 2, SalesOrder.ORDER_NO, SalesOrder.CUSTOMER_ID, SalesOrder.CUSTOMER_REFERENCE,
            SalesOrder.ORDER_DATE, SalesOrder.REQUESTED_DATE, SalesOrder.CURRENCY_ID, SalesOrder.PLACE_OF_SUPPLY,
            SalesOrder.LOCATION_ID, SalesOrder.SALES_STAFF_ID, SalesOrder.STATUS)
        .section("discount", 2, SalesOrder.DISCOUNT_PERCENT, SalesOrder.DISCOUNT_AMOUNT,
            SalesOrder.DISCOUNT_REASON_CODE)
        .section("taxExemption", 2, SalesOrder.TAX_EXEMPTION_CODE, SalesOrder.TAX_EXEMPTION_NUMBER,
            SalesOrder.TAX_EXEMPTION_HOLDER)
        .section("notes", 1, SalesOrder.NOTES)
        .promoted(SalesOrder.ORDER_NO, SalesOrder.CUSTOMER_ID, SalesOrder.ORDER_DATE, SalesOrder.STATUS)
        .additional(SalesOrder.CUSTOMER_REFERENCE, SalesOrder.REQUESTED_DATE)
        .collection(SalesOrder.LINES_REL, c -> c
            .columns(SalesOrderLine.PRODUCT_ID, SalesOrderLine.DESCRIPTION, SalesOrderLine.QUANTITY,
                SalesOrderLine.UNIT_OF_MEASURE_ID, SalesOrderLine.LIST_PRICE, SalesOrderLine.UNIT_PRICE,
                SalesOrderLine.PRICE_OVERRIDE_REASON_CODE, SalesOrderLine.DISCOUNT_PERCENT,
                SalesOrderLine.DISCOUNT_AMOUNT, SalesOrderLine.DISCOUNT_REASON_CODE,
                SalesOrderLine.ORDER_DISCOUNT_AMOUNT, SalesOrderLine.TAX_CATEGORY_CODE,
                SalesOrderLine.LINE_AMOUNT, SalesOrderLine.TAX_AMOUNT, SalesOrderLine.SALES_STAFF_ID,
                SalesOrderLine.POSTED_INVOICE_ID)
            .footerSum(SalesOrderLine.LINE_AMOUNT, SalesOrderLine.TAX_AMOUNT)
            .editable())
        .summary(SalesOrder.LINE_DISCOUNT_TOTAL, SalesOrder.ORDER_DISCOUNT_TOTAL, SalesOrder.SUBTOTAL,
            SalesOrder.GST_AMOUNT, SalesOrder.HST_AMOUNT, SalesOrder.QST_AMOUNT,
            SalesOrder.PST_AMOUNT, SalesOrder.TAX_TOTAL, SalesOrder.TOTAL));
    entities.layout(PostedSalesOrder.DEF, RecordLayout.of(PostedSalesOrder.DEF)
        .section("general", 2, PostedSalesOrder.ORDER_NO, PostedSalesOrder.CUSTOMER_ID, PostedSalesOrder.CUSTOMER_REFERENCE,
            PostedSalesOrder.ORDER_DATE, PostedSalesOrder.REQUESTED_DATE, PostedSalesOrder.CURRENCY_ID, PostedSalesOrder.PLACE_OF_SUPPLY,
            PostedSalesOrder.LOCATION_ID, PostedSalesOrder.SALES_STAFF_ID, PostedSalesOrder.STATUS)
        .section("completion", 2, PostedSalesOrder.COMPLETED_AT, PostedSalesOrder.COMPLETED_BY,
            PostedSalesOrder.CLOSE_REASON)
        .section("discount", 2, PostedSalesOrder.DISCOUNT_PERCENT, PostedSalesOrder.DISCOUNT_AMOUNT,
            PostedSalesOrder.DISCOUNT_REASON_CODE)
        .section("taxExemption", 2, PostedSalesOrder.TAX_EXEMPTION_CODE, PostedSalesOrder.TAX_EXEMPTION_NUMBER,
            PostedSalesOrder.TAX_EXEMPTION_HOLDER)
        .section("notes", 1, PostedSalesOrder.NOTES)
        .promoted(PostedSalesOrder.ORDER_NO, PostedSalesOrder.CUSTOMER_ID, PostedSalesOrder.ORDER_DATE, PostedSalesOrder.STATUS)
        .additional(PostedSalesOrder.CUSTOMER_REFERENCE, PostedSalesOrder.REQUESTED_DATE)
        .collection(PostedSalesOrder.LINES_REL, c -> c
            .columns(PostedSalesOrderLine.PRODUCT_ID, PostedSalesOrderLine.DESCRIPTION, PostedSalesOrderLine.QUANTITY,
                PostedSalesOrderLine.UNIT_OF_MEASURE_ID, PostedSalesOrderLine.LIST_PRICE, PostedSalesOrderLine.UNIT_PRICE,
                PostedSalesOrderLine.PRICE_OVERRIDE_REASON_CODE, PostedSalesOrderLine.DISCOUNT_PERCENT,
                PostedSalesOrderLine.DISCOUNT_AMOUNT, PostedSalesOrderLine.DISCOUNT_REASON_CODE,
                PostedSalesOrderLine.ORDER_DISCOUNT_AMOUNT, PostedSalesOrderLine.TAX_CATEGORY_CODE,
                PostedSalesOrderLine.LINE_AMOUNT, PostedSalesOrderLine.TAX_AMOUNT, PostedSalesOrderLine.SALES_STAFF_ID,
                PostedSalesOrderLine.POSTED_INVOICE_ID)
            .footerSum(PostedSalesOrderLine.LINE_AMOUNT, PostedSalesOrderLine.TAX_AMOUNT)
)
        .summary(PostedSalesOrder.LINE_DISCOUNT_TOTAL, PostedSalesOrder.ORDER_DISCOUNT_TOTAL, PostedSalesOrder.SUBTOTAL,
            PostedSalesOrder.GST_AMOUNT, PostedSalesOrder.HST_AMOUNT, PostedSalesOrder.QST_AMOUNT,
            PostedSalesOrder.PST_AMOUNT, PostedSalesOrder.TAX_TOTAL, PostedSalesOrder.TOTAL));
    entities.layout(PostedSalesInvoice.DEF, RecordLayout.of(PostedSalesInvoice.DEF)
        .section("general", 2, PostedSalesInvoice.INVOICE_NO, PostedSalesInvoice.KIND,
            PostedSalesInvoice.STATUS, PostedSalesInvoice.CUSTOMER_ID, PostedSalesInvoice.CREDITED_INVOICE_ID,
            PostedSalesInvoice.CUSTOMER_REFERENCE, PostedSalesInvoice.INVOICE_DATE, PostedSalesInvoice.DUE_DATE,
            PostedSalesInvoice.CURRENCY_ID, PostedSalesInvoice.PLACE_OF_SUPPLY, PostedSalesInvoice.LOCATION_ID,
            PostedSalesInvoice.SALES_STAFF_ID)
        .section("posting", 2, PostedSalesInvoice.POSTED_AT, PostedSalesInvoice.POSTED_BY,
            PostedSalesInvoice.STAFF_ID, PostedSalesInvoice.EXCHANGE_RATE, PostedSalesInvoice.JOURNAL_ENTRY_ID,
            PostedSalesInvoice.CREDITED_TOTAL)
        .section("billTo", 2, PostedSalesInvoice.BILL_TO_NAME, PostedSalesInvoice.BILL_TO_ADDRESS_LINE1,
            PostedSalesInvoice.BILL_TO_ADDRESS_LINE2, PostedSalesInvoice.BILL_TO_CITY,
            PostedSalesInvoice.BILL_TO_PROVINCE_CODE, PostedSalesInvoice.BILL_TO_POSTAL_CODE,
            PostedSalesInvoice.BILL_TO_COUNTRY_CODE)
        .section("discount", 2, PostedSalesInvoice.DISCOUNT_PERCENT, PostedSalesInvoice.DISCOUNT_AMOUNT,
            PostedSalesInvoice.DISCOUNT_REASON_CODE)
        .section("taxExemption", 2, PostedSalesInvoice.TAX_EXEMPTION_CODE, PostedSalesInvoice.TAX_EXEMPTION_NUMBER,
            PostedSalesInvoice.TAX_EXEMPTION_HOLDER)
        .section("notes", 1, PostedSalesInvoice.NOTES)
        .promoted(PostedSalesInvoice.INVOICE_NO, PostedSalesInvoice.CUSTOMER_ID, PostedSalesInvoice.INVOICE_DATE,
            PostedSalesInvoice.STATUS)
        .additional(PostedSalesInvoice.CUSTOMER_REFERENCE, PostedSalesInvoice.EXCHANGE_RATE,
            PostedSalesInvoice.BILL_TO_ADDRESS_LINE1, PostedSalesInvoice.BILL_TO_ADDRESS_LINE2,
            PostedSalesInvoice.BILL_TO_CITY, PostedSalesInvoice.BILL_TO_PROVINCE_CODE,
            PostedSalesInvoice.BILL_TO_POSTAL_CODE, PostedSalesInvoice.BILL_TO_COUNTRY_CODE)
        .collection(PostedSalesInvoice.LINES_REL, c -> c
            .columns(PostedSalesInvoiceLine.PRODUCT_ID, PostedSalesInvoiceLine.DESCRIPTION,
                PostedSalesInvoiceLine.QUANTITY, PostedSalesInvoiceLine.UNIT_OF_MEASURE_ID,
                PostedSalesInvoiceLine.LIST_PRICE, PostedSalesInvoiceLine.UNIT_PRICE,
                PostedSalesInvoiceLine.PRICE_OVERRIDE_REASON_CODE, PostedSalesInvoiceLine.DISCOUNT_PERCENT,
                PostedSalesInvoiceLine.DISCOUNT_AMOUNT, PostedSalesInvoiceLine.DISCOUNT_REASON_CODE,
                PostedSalesInvoiceLine.ORDER_DISCOUNT_AMOUNT, PostedSalesInvoiceLine.TAX_CATEGORY_CODE,
                PostedSalesInvoiceLine.LINE_AMOUNT, PostedSalesInvoiceLine.TAX_AMOUNT,
                PostedSalesInvoiceLine.SALES_STAFF_ID, PostedSalesInvoiceLine.CREDITED_LINE_ID,
                PostedSalesInvoiceLine.RETURN_TO_STOCK, PostedSalesInvoiceLine.COST_AMOUNT)
            .footerSum(PostedSalesInvoiceLine.LINE_AMOUNT, PostedSalesInvoiceLine.TAX_AMOUNT))
        .summary(PostedSalesInvoice.LINE_DISCOUNT_TOTAL, PostedSalesInvoice.ORDER_DISCOUNT_TOTAL,
            PostedSalesInvoice.SUBTOTAL, PostedSalesInvoice.GST_AMOUNT, PostedSalesInvoice.HST_AMOUNT,
            PostedSalesInvoice.QST_AMOUNT, PostedSalesInvoice.PST_AMOUNT, PostedSalesInvoice.TAX_TOTAL,
            PostedSalesInvoice.TOTAL));
    entities.layout(SalesRegisterEntry.DEF, RecordLayout.of(SalesRegisterEntry.DEF)
        .section("general", 2, SalesRegisterEntry.ENTRY_DATE, SalesRegisterEntry.SOURCE_TYPE,
            SalesRegisterEntry.SOURCE_NO, SalesRegisterEntry.CUSTOMER_ID, SalesRegisterEntry.CUSTOMER_ORDER_NO,
            SalesRegisterEntry.SITE_ID, SalesRegisterEntry.STAFF_ID)
        .section("amounts", 2, SalesRegisterEntry.GROSS_AMOUNT, SalesRegisterEntry.DISCOUNT_AMOUNT,
            SalesRegisterEntry.NET_AMOUNT, SalesRegisterEntry.TAX_AMOUNT, SalesRegisterEntry.TOTAL)
        .section("payment", 2, SalesRegisterEntry.DEPOSIT_TAKEN, SalesRegisterEntry.DEPOSIT_APPLIED,
            SalesRegisterEntry.PAID_AMOUNT, SalesRegisterEntry.CHANGE_GIVEN, SalesRegisterEntry.CASH_ROUNDING,
            SalesRegisterEntry.ON_ACCOUNT)
        .collection(SalesRegisterEntry.LINKS_REL, c -> c
            .columns(SalesRegisterLink.KIND, SalesRegisterLink.TARGET_NO)));

    documents.register(routes, SETUP_PATH, Document.of(SalesSetup.DEF)
        .collection(SalesSetup.CATEGORY_ACCOUNTS_REL)
        .rules(new SalesSetupService(generalLedger, new FindSetupIdOperation(repository), inventory)), SETUP);
    entities.layout(SalesSetup.DEF, RecordLayout.of(SalesSetup.DEF)
        .section("accounts", 2, SalesSetup.RECEIVABLES_ACCOUNT_ID, SalesSetup.REVENUE_ACCOUNT_ID)
        .section("taxes", 2, SalesSetup.GST_ACCOUNT_ID, SalesSetup.HST_ACCOUNT_ID, SalesSetup.QST_ACCOUNT_ID,
            SalesSetup.PST_ACCOUNT_ID)
        .section("stock", 2, SalesSetup.DEFAULT_LOCATION_ID)
        .section("receivables", 2, SalesSetup.DEFAULT_PAYMENT_DAYS)
        .collection(SalesSetup.CATEGORY_ACCOUNTS_REL, c -> c
            .columns(SalesCategoryAccount.PRODUCT_CATEGORY_ID, SalesCategoryAccount.REVENUE_ACCOUNT_ID).editable()));
  }

  /** The list of invoices, or of credit notes. */
  private static Link invoicesOf(InvoiceKind kind) {
    return Link.toList(SalesInvoice.DEF.name()).where(SalesInvoice.KIND.name(), Operator.EQUALS,
        Link.value(kind.name()));
  }

  /** The codes of that kind; /meta keeps the picker to enabled ones, as for every lookup. */
  private static <E> void reasonLookup(EntityEndpoints entities, EntityDefinition<E> entity,
      Field<E, String> field, ReasonKind kind) {
    entities.lookup(entity, field, () -> ReasonCode.DEF, ReasonCode.CODE.name(),
        Map.of(ReasonCode.KIND.name(), kind.name()));
  }
}
