package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.time.Clock;
import java.time.Duration;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ProductCategory;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindConflictsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindDiscountLimitsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindDueChangesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindReasonCodesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.ListReasonCodesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindPendingPricesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindLowestPricesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindRegularPricesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.LockPriceChangeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.MarkPriceChangeAppliedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.MarkPriceChangeApprovedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.MarkPriceChangeCancelledOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.WriteInitialPriceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.WriteRegularPriceOperation;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentType;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentTypes;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.DefaultSchedule;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobType;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.EntitySetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.FactBox;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged;

/**
 * Pricing (docs/ARCHITECTURE.md §32), steps 1 to 3: dated prices, price
 * changes, reason codes and discount limits per role (the discounts
 * themselves are on the documents' lines, checked by their rules through
 * PricingApi.limits).
 *
 * <pre>
 * QUERY /pricing/prices          GET /pricing/prices/{id}     (read-only: the price history)
 * QUERY /pricing/price-changes   GET / PATCH / DELETE /pricing/price-changes/{id}   POST   (drafts)
 * POST /pricing/price-changes/{id}/approve   (and .../approve/bulk)
 * POST /pricing/price-changes/{id}/cancel    (and .../cancel/bulk)
 * POST /pricing/price-changes/{id}/add-category    {"productCategoryId"}            (a draft's fill actions)
 * POST /pricing/price-changes/{id}/adjust-prices   {"percent"?, "ending"?, "rounding"?, "productCategoryId"?}
 * GET  /pricing/price-changes/{id}/pdf             (the shelf labels; and POST .../pdf/bulk)
 * QUERY /pricing/reason-codes    GET / PATCH / DELETE /pricing/reason-codes/{id}    POST
 * QUERY /pricing/discount-limits GET / PATCH / DELETE /pricing/discount-limits/{id} POST  (one per role)
 * </pre>
 *
 * A product's prices are periods from a date on (product_prices), written
 * when it is created (its first price) and when a price change takes effect,
 * never edited. PricingApi gives the price on a date to documents. The job
 * pricing.apply-price-changes applies approved changes once their date comes.
 *
 * Depends on users (UsersApi: roles, for limits), items (ItemsApi, the Product relation, its creation
 * event) and company (the base currency, for margins). Comes after them and
 * before sales, which asks it for prices, in AllModules.
 */
public class PricingModule implements ERPModule {

  static final String PRICE_PERMISSION = "pricing.price";
  static final String CHANGE_PERMISSION = "pricing.priceChange";
  static final String REASON_PERMISSION = "pricing.reasonCode";
  static final String LIMIT_PERMISSION = "pricing.discountLimit";
  public static final String CHANGES_PATH = "/pricing/price-changes";

  /** Offered on a draft to holders of pricing.priceChange.approve. */
  static final ResourceAction APPROVE = ResourceAction.onRecord("approve").post("/approve")
      .permission(PriceChangeApprovalService.APPROVE_PERMISSION).confirm()
      .when(PriceChangeService::draft);

  /** Offered on an approved change waiting for its date. */
  static final ResourceAction CANCEL = ResourceAction.onRecord("cancel").post("/cancel")
      .permission(PriceChangeApprovalService.APPROVE_PERMISSION).confirm()
      .when(PriceChangeService::approved);

  /** Adds the category's enabled products a draft doesn't have yet, each at its current price. */
  static final ResourceAction ADD_CATEGORY = ResourceAction.onRecord("addCategory").post("/add-category")
      .permission(PriceChangeFillService.UPDATE_PERMISSION)
      .param(ActionParam.reference(PriceChangeFillForm.CATEGORY, () -> ProductCategory.DEF).required())
      .when(PriceChangeService::draft);

  /** Sets a draft's new prices from the current ones by a percentage, and / or brings them to an ending. */
  static final ResourceAction ADJUST_PRICES = ResourceAction.onRecord("adjustPrices").post("/adjust-prices")
      .permission(PriceChangeFillService.UPDATE_PERMISSION)
      .param(ActionParam.decimal(PriceChangeFillForm.PERCENT).min(PriceChangeFillForm.MIN_PERCENT.toPlainString())
          .max(PriceChangeFillForm.MAX_PERCENT.toPlainString()))
      .param(ActionParam.decimal(PriceChangeFillForm.ENDING).min("0")
          .max(PriceChangeFillForm.MAX_ENDING.toPlainString()))
      .param(ActionParam.enumeration(PriceChangeFillForm.ROUNDING, PriceRounding.class))
      .param(ActionParam.reference(PriceChangeFillForm.CATEGORY, () -> ProductCategory.DEF))
      .when(PriceChangeService::draft);

  private final Clock clock;
  private final PricingRepository repository = new PricingRepository();
  private final FindRegularPricesOperation findRegular = new FindRegularPricesOperation(repository);
  private final LockPriceChangeOperation lockChange = new LockPriceChangeOperation(repository);
  private PriceChangeApplyService applier; // built in registerServices, used by registerJobs and registerRoutes
  private InitialPriceService initialPrices; // built in registerServices, used by registerEventHandlers

  public PricingModule(Clock clock) {
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "pricing";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions
        .declare(PRICE_PERMISSION + ".read", "See products' prices and their history")
        .declareEntity(CHANGE_PERMISSION, "price changes (drafts: approved ones are never changed or deleted)")
        .declare(PriceChangeApprovalService.APPROVE_PERMISSION,
            "Approve price changes, which then take effect on their date, and cancel approved ones")
        .declareEntity(REASON_PERMISSION, "reason codes (why a discount, a price override, a return...)")
        .declareEntity(LIMIT_PERMISSION, "discount limits per role (install-wide, as roles are)");
  }

  @Override
  public void registerDocumentTypes(DocumentTypes documentTypes) {
    documentTypes.register(DocumentType.of(PriceChangeApprovalService.DOCUMENT_TYPE, "Price changes")
        .withGaplessSeries("PC", "PC-{SEQ:6}"));
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(ProductPrice.class, PriceChange.class, PriceChangeLine.class, ReasonCode.class,
        DiscountLimit.class);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    ItemsApi items = serviceRegistry.get(ItemsApi.class);
    AuditLog audit = serviceRegistry.get(AuditLog.class);
    serviceRegistry.register(PricingApi.class, new PricingApiService(findRegular,
        serviceRegistry.get(UsersApi.class), new FindDiscountLimitsOperation(repository),
        new FindReasonCodesOperation(repository), new FindLowestPricesOperation(repository),
        new ListReasonCodesOperation(repository)));
    applier = new PriceChangeApplyService(serviceRegistry.get(UnitOfWorkFactory.class), items, clock, findRegular,
        new WriteRegularPriceOperation(repository), new MarkPriceChangeAppliedOperation(repository, audit),
        lockChange, new FindDueChangesOperation(repository));
    initialPrices = new InitialPriceService(new WriteInitialPriceOperation(repository));
  }

  @Override
  public void registerEventHandlers(EventBus eventBus, ServiceRegistry services) {
    // a new product's first price, in the creating transaction
    eventBus.subscribe(EntityChanged.class, EntityChanged.on(Product.DEF, initialPrices::onChange));
  }

  @Override
  public void registerJobs(Scheduler scheduler, ServiceRegistry serviceRegistry) {
    scheduler.register(JobType.of(PriceChangeApplyService.JOB_KEY,
        "Applies approved price changes whose effective date has come, in each company's time zone",
        applier::applyDue)
        .withTimeout(Duration.ofMinutes(10))
        .withScope(JobType.Scope.SYSTEM)
        .withDefaultSchedule(DefaultSchedule.cron("Apply price changes", "*/15 * * * *", "America/Toronto")));
  }

  /** A profile's reason-codes.json (§34): the till's reasons, by code. */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    steps.register(new EntitySetupStep("reason-codes", ReasonCode.DEF, serviceRegistry.get(EntityEndpoints.class),
        serviceRegistry.get(DocumentEndpoints.class)));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    EntityEndpoints crud = serviceRegistry.get(EntityEndpoints.class);
    DocumentEndpoints documents = serviceRegistry.get(DocumentEndpoints.class);
    ItemsApi items = serviceRegistry.get(ItemsApi.class);
    AuditLog audit = serviceRegistry.get(AuditLog.class);

    // the price history, read-only (§32.2), and on the product its latest prices (§32.3)
    crud.register(routes, "/pricing/prices", ProductPrice.DEF, PRICE_PERMISSION, Action.READ);
    crud.factbox(Product.DEF, FactBox.list("prices", Link.toList(ProductPrice.DEF.name())
        .where(ProductPrice.PRODUCT_ID.name(), Operator.EQUALS, Link.row("id")))
        .columns(ProductPrice.PRICE_TYPE.name(), ProductPrice.UNIT_PRICE.name(), ProductPrice.STARTS_ON.name(),
            ProductPrice.ENDS_ON.name(), ProductPrice.SOURCE_ID.name())
        .limit(FactBox.DEFAULT_ROWS));

    // reason codes (§32.5) and the discount limits per role (§32.7)
    crud.register(routes, "/pricing/reason-codes", ReasonCode.DEF, REASON_PERMISSION);
    crud.rules(ReasonCode.DEF, new ReasonCodeRules(serviceRegistry.get(GeneralLedgerApi.class)));
    crud.register(routes, "/pricing/discount-limits", DiscountLimit.DEF, LIMIT_PERMISSION);

    // price changes (§32.4): drafts, then approve, cancel
    UnitOfWorkFactory uowFactory = serviceRegistry.get(UnitOfWorkFactory.class);
    PriceChangeService rules = new PriceChangeService(items, serviceRegistry.get(CompanyApi.class), findRegular,
        new FindPendingPricesOperation(repository));
    Document changes = Document.of(PriceChange.DEF)
        .collection(PriceChange.LINES_REL)
        .rules(rules);
    documents.register(routes, CHANGES_PATH, changes, CHANGE_PERMISSION);
    // the draft's fill actions, saved as an edit of the draft would be
    var fill = new PriceChangeFillService(uowFactory, serviceRegistry.get(PermissionChecker.class), documents,
        changes, items, rules, lockChange);
    new PriceChangeFillController(crud, documents, changes)
        .register(routes, ADD_CATEGORY, fill::addCategory)
        .register(routes, ADJUST_PRICES, fill::adjustPrices);
    // the shelf labels, once approved (§32.4)
    crud.print(routes, CHANGES_PATH, PriceChange.DEF, CHANGE_PERMISSION + ".read",
        new PriceChangeLabelsService(documents, changes, items, uowFactory));
    var approval = new PriceChangeApprovalService(uowFactory,
        serviceRegistry.get(PermissionChecker.class), items, serviceRegistry.get(DocumentNumbers.class), clock,
        lockChange, new FindConflictsOperation(repository), new MarkPriceChangeApprovedOperation(repository, audit),
        new MarkPriceChangeCancelledOperation(repository, audit), applier);
    documents.posting(routes, CHANGES_PATH, changes, APPROVE, approval::approve);
    documents.posting(routes, CHANGES_PATH, changes, CANCEL, approval::cancel);
    crud.layout(PriceChange.DEF, RecordLayout.of(PriceChange.DEF)
        .section("general", 2, PriceChange.EFFECTIVE_DATE, PriceChange.DESCRIPTION)
        .section("approval", 2, PriceChange.CHANGE_NO, PriceChange.STATUS, PriceChange.APPROVED_AT,
            PriceChange.APPROVED_BY, PriceChange.APPLIED_AT, PriceChange.CANCELLED_AT, PriceChange.CANCELLED_BY)
        .promoted(PriceChange.EFFECTIVE_DATE, PriceChange.STATUS)
        .collection(PriceChange.LINES_REL, c -> c
            .columns(PriceChangeLine.PRODUCT_ID, PriceChangeLine.CURRENT_PRICE, PriceChangeLine.NEW_PRICE,
                PriceChangeLine.CHANGE_PERCENT, PriceChangeLine.UNIT_COST, PriceChangeLine.MARGIN_PERCENT)
            .editable()));
  }
}
