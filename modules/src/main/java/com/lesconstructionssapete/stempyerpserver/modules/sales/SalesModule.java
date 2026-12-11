package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.time.Clock;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.ReasonCode;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ApplyCreditOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.CheckCustomerInvoicesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindInvoiceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindOwnSalesStaffOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindSalesStaffOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindSetupIdOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCommissionPlansOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCommissionReportOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCustomerActivityOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadInvoiceForPostingOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadLineCommissionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadPostingSetupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadSalesStatisticsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.MarkInvoicePostedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.ReassignSalesStaffOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordCommissionsOperation;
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
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Sales (docs/ARCHITECTURE.md §28): invoices at /sales/invoices, drafts on
 * the document routes and POST /sales/invoices/{id}/post (the "post" action,
 * also on selected drafts at POST /sales/invoices/post/bulk),
 * and the posting setup at /sales/setup, a document whose lines are the
 * revenue accounts per product category. Last in AllModules: it uses the
 * customers, items, tax, company and gl modules' APIs.
 */
public class SalesModule implements ERPModule {

  static final String SETUP = "sales.setup";
  public static final String SETUP_PATH = "/sales/setup";
  static final String INVOICE = "sales.invoice";
  public static final String INVOICES_PATH = "/sales/invoices";
  static final String SALES_STAFF = "sales.salesStaff";
  static final String COMMISSION_PLAN = "sales.commissionPlan";

  /** Offered on a draft to holders of sales.invoice.post; the confirmation names the total. */
  static final ResourceAction POST = ResourceAction.onRecord("post").post("/post")
      .permission(SalesPostingService.POST_PERMISSION).confirm()
      .when(row -> !SalesInvoiceService.posted(row));

  private final SalesRepository repository = new SalesRepository();
  private final SalesStaffRepository staffRepository = new SalesStaffRepository();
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
    permissions.declareEntity(INVOICE, "sales invoices (drafts: posted ones are never changed or deleted)");
    permissions.declare(SalesPostingService.POST_PERMISSION,
        "Post sales invoices: number them and record them in the general ledger");
    permissions.declareEntity(SALES_STAFF, "sales staff (who sales are allocated to, for figures and commissions)");
    permissions.declareEntity(COMMISSION_PLAN, "commission plans and their rates");
    permissions.declare(CommissionService.READ, "See commission entries and the commissions report");
    permissions.declare(CommissionService.REASSIGN,
        "Move a posted invoice's lines to another sales staff member, and their commissions with them");
  }

  /** A customer with invoices can't be deleted (§28.9): disabled, it keeps its history. */
  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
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
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(SalesSetup.class, SalesCategoryAccount.class, SalesInvoice.class,
        SalesInvoiceLine.class, SalesStaff.class, CommissionPlan.class, CommissionPlanRate.class,
        CommissionEntry.class);
  }

  /** A profile's sales-setup.json: the setup document, its category lines included. */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    steps.register(EntitySetupStep.onePerCompany("sales-setup", SalesSetup.DEF,
        serviceRegistry.get(EntityEndpoints.class), serviceRegistry.get(DocumentEndpoints.class)));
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
    var findStaff = new FindSalesStaffOperation(staffRepository);
    Document invoices = Document.of(SalesInvoice.DEF)
        .collection(SalesInvoice.LINES_REL)
        .rules(new SalesInvoiceService(customers, items, serviceRegistry.get(PricingApi.class), taxes, company,
            findInvoice, findStaff, new FindOwnSalesStaffOperation(staffRepository)));
    documents.register(routes, INVOICES_PATH, invoices, INVOICE);

    // invoices and credit notes post journal entries of these types (§23.15 C12): a Navigate on each, and an
    // entry's source number opens it
    entities.source(SalesInvoice.DEF, SalesPostingService.DOCUMENT_TYPE, SalesPostingService.CREDIT_NOTE_TYPE);
    // the Role Center's sales cues (§23.15 D15), for whoever can read invoices
    entities.cue(Cue.of("salesDraftInvoices", invoicesOf(InvoiceKind.INVOICE)
        .where(SalesInvoice.STATUS.name(), Operator.EQUALS, Link.value(InvoiceStatus.DRAFT.name()))));
    entities.cue(Cue.of("salesDraftCreditNotes", invoicesOf(InvoiceKind.CREDIT_NOTE)
        .where(SalesInvoice.STATUS.name(), Operator.EQUALS, Link.value(InvoiceStatus.DRAFT.name()))));
    entities.cue(Cue.of("salesInvoicesThisMonth", invoicesOf(InvoiceKind.INVOICE)
        .where(SalesInvoice.STATUS.name(), Operator.EQUALS, Link.value(InvoiceStatus.POSTED.name()))
        .where(SalesInvoice.INVOICE_DATE.name(), Operator.GREATER_THAN_OR_EQUALS, Link.startOfMonth())));
    var commissions = new CommissionPostingService(findStaff, new LoadCommissionPlansOperation(staffRepository),
        new RecordCommissionsOperation(staffRepository));
    var posting = new SalesPostingService(uowFactory, permissions, customers, items, taxes, company,
        serviceRegistry.get(CurrencyResolver.class), generalLedger, serviceRegistry.get(DocumentNumbers.class),
        serviceRegistry.get(EventBus.class), clock, new LoadInvoiceForPostingOperation(repository),
        new LoadPostingSetupOperation(repository), new MarkInvoicePostedOperation(repository, audit), findInvoice,
        new ApplyCreditOperation(repository, audit), commissions);
    // posting (§28.5): the action, POST /sales/invoices/{id}/post answering with the posted invoice, and on
    // selected drafts POST /sales/invoices/post/bulk (§23.15 B8)
    documents.posting(routes, INVOICES_PATH, invoices, POST, posting::post);
    // statistics in the base currency, FactBoxes, the Role Center's sales KPI (§23.15 D16)
    new SalesStatisticsController(new SalesStatisticsService(uowFactory, permissions, company,
        new LoadSalesStatisticsOperation(repository), new LoadCustomerActivityOperation(repository)), entities)
        .register(routes);
    // sales staff, commission plans and entries; reassigning a posted invoice; the reports (§33.11)
    entities.register(routes, "/sales/sales-staff", SalesStaff.DEF, SALES_STAFF);
    documents.register(routes, "/sales/commission-plans", Document.of(CommissionPlan.DEF)
        .collection(CommissionPlan.RATES_REL).rules(new CommissionPlanRules()), COMMISSION_PLAN);
    entities.layout(CommissionPlan.DEF, RecordLayout.of(CommissionPlan.DEF)
        .section("general", 2, CommissionPlan.CODE, CommissionPlan.NAME, CommissionPlan.BASIS,
            CommissionPlan.EARNED_ON, CommissionPlan.DEFAULT_RATE_PERCENT)
        .collection(CommissionPlan.RATES_REL, c -> c
            .columns(CommissionPlanRate.PRODUCT_CATEGORY_ID, CommissionPlanRate.PRODUCT_ID,
                CommissionPlanRate.RATE_PERCENT).editable()));
    entities.register(routes, "/sales/commission-entries", CommissionEntry.DEF, "sales.commission", Action.READ);
    new CommissionController(new CommissionService(uowFactory, permissions, items, company,
        serviceRegistry.get(UserDirectory.class), clock, commissions, new LoadInvoiceForPostingOperation(repository),
        new LoadLineCommissionsOperation(staffRepository), new ReassignSalesStaffOperation(staffRepository, audit),
        new LoadCommissionReportOperation(staffRepository)), entities, documents, invoices).register(routes);
    // the reason fields pick among the enabled reason codes of their kind (§32.5); SalesDiscountRules checks them
    reasonLookup(entities, SalesInvoice.DEF, SalesInvoice.DISCOUNT_REASON_CODE, ReasonKind.DISCOUNT);
    reasonLookup(entities, SalesInvoiceLine.DEF, SalesInvoiceLine.DISCOUNT_REASON_CODE, ReasonKind.DISCOUNT);
    reasonLookup(entities, SalesInvoiceLine.DEF, SalesInvoiceLine.PRICE_OVERRIDE_REASON_CODE,
        ReasonKind.PRICE_OVERRIDE);
    // printing (docs/ARCHITECTURE.md §29.4): GET /sales/invoices/{id}/pdf, invoices and credit notes alike
    entities.print(routes, INVOICES_PATH, SalesInvoice.DEF, INVOICE + ".read",
        new SalesInvoicePrintService(documents, invoices, customers, uowFactory));
    entities.layout(SalesInvoice.DEF, RecordLayout.of(SalesInvoice.DEF)
        .section("general", 2, SalesInvoice.KIND, SalesInvoice.CUSTOMER_ID, SalesInvoice.CREDITED_INVOICE_ID,
            SalesInvoice.CUSTOMER_REFERENCE, SalesInvoice.INVOICE_DATE, SalesInvoice.DUE_DATE,
            SalesInvoice.CURRENCY_ID, SalesInvoice.PLACE_OF_SUPPLY, SalesInvoice.SALES_STAFF_ID)
        .section("posting", 2, SalesInvoice.INVOICE_NO, SalesInvoice.STATUS, SalesInvoice.POSTED_AT,
            SalesInvoice.POSTED_BY, SalesInvoice.STAFF_ID, SalesInvoice.EXCHANGE_RATE, SalesInvoice.JOURNAL_ENTRY_ID,
            SalesInvoice.CREDITED_TOTAL)
        .section("billTo", 2, SalesInvoice.BILL_TO_NAME, SalesInvoice.BILL_TO_ADDRESS_LINE1,
            SalesInvoice.BILL_TO_ADDRESS_LINE2, SalesInvoice.BILL_TO_CITY, SalesInvoice.BILL_TO_PROVINCE_CODE,
            SalesInvoice.BILL_TO_POSTAL_CODE, SalesInvoice.BILL_TO_COUNTRY_CODE)
        .section("discount", 2, SalesInvoice.DISCOUNT_PERCENT, SalesInvoice.DISCOUNT_AMOUNT,
            SalesInvoice.DISCOUNT_REASON_CODE, SalesInvoice.DISCOUNT_APPROVED_BY_USER_ID)
        .section("notes", 1, SalesInvoice.NOTES)
        // what a collapsed section still shows, and what waits behind "Show more" (§23.15 D14)
        .promoted(SalesInvoice.CUSTOMER_ID, SalesInvoice.INVOICE_DATE, SalesInvoice.STATUS)
        .additional(SalesInvoice.CUSTOMER_REFERENCE, SalesInvoice.EXCHANGE_RATE,
            SalesInvoice.BILL_TO_ADDRESS_LINE1, SalesInvoice.BILL_TO_ADDRESS_LINE2, SalesInvoice.BILL_TO_CITY,
            SalesInvoice.BILL_TO_PROVINCE_CODE, SalesInvoice.BILL_TO_POSTAL_CODE, SalesInvoice.BILL_TO_COUNTRY_CODE)
        .collection(SalesInvoice.LINES_REL, c -> c
            .columns(SalesInvoiceLine.PRODUCT_ID, SalesInvoiceLine.DESCRIPTION, SalesInvoiceLine.QUANTITY,
                SalesInvoiceLine.UNIT_OF_MEASURE_ID, SalesInvoiceLine.LIST_PRICE, SalesInvoiceLine.UNIT_PRICE,
                SalesInvoiceLine.PRICE_OVERRIDE_REASON_CODE, SalesInvoiceLine.DISCOUNT_PERCENT,
                SalesInvoiceLine.DISCOUNT_AMOUNT, SalesInvoiceLine.DISCOUNT_REASON_CODE,
                SalesInvoiceLine.ORDER_DISCOUNT_AMOUNT, SalesInvoiceLine.TAX_CATEGORY_CODE,
                SalesInvoiceLine.LINE_AMOUNT, SalesInvoiceLine.TAX_AMOUNT, SalesInvoiceLine.SALES_STAFF_ID,
                SalesInvoiceLine.APPROVED_BY_USER_ID)
            .footerSum(SalesInvoiceLine.LINE_AMOUNT, SalesInvoiceLine.TAX_AMOUNT)
            .editable())
        .summary(SalesInvoice.LINE_DISCOUNT_TOTAL, SalesInvoice.ORDER_DISCOUNT_TOTAL, SalesInvoice.SUBTOTAL,
            SalesInvoice.GST_AMOUNT, SalesInvoice.HST_AMOUNT, SalesInvoice.QST_AMOUNT,
            SalesInvoice.PST_AMOUNT, SalesInvoice.TAX_TOTAL, SalesInvoice.TOTAL));

    documents.register(routes, SETUP_PATH, Document.of(SalesSetup.DEF)
        .collection(SalesSetup.CATEGORY_ACCOUNTS_REL)
        .rules(new SalesSetupService(generalLedger, new FindSetupIdOperation(repository))), SETUP);
    entities.layout(SalesSetup.DEF, RecordLayout.of(SalesSetup.DEF)
        .section("accounts", 2, SalesSetup.RECEIVABLES_ACCOUNT_ID, SalesSetup.REVENUE_ACCOUNT_ID)
        .section("taxes", 2, SalesSetup.GST_ACCOUNT_ID, SalesSetup.HST_ACCOUNT_ID, SalesSetup.QST_ACCOUNT_ID,
            SalesSetup.PST_ACCOUNT_ID)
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
