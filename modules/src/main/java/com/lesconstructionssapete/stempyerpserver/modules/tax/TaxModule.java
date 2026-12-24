package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.time.Clock;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxSetupRepository.Table;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.CheckTaxRowInUseOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.CheckTaxRuleOverlapOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.CreateTaxRowOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.FindJurisdictionParentOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.FindTaxCategoryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.FindTaxExemptionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.ListTaxExemptionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.FindTaxIdOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.LoadTaxRuleSetOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.EntitySetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Sales taxes (docs/ARCHITECTURE.md §19): publishes TaxApi, and the admin
 * routes of a company's tax data (§19.6), which starts from its setup profiles
 * (§34, TaxSetupService). Jurisdictions and categories are disabled, never
 * deleted; rates, groups (with their lines) and rules may be deleted while
 * nothing uses them.
 */
public class TaxModule implements ERPModule {

  static final String JURISDICTION_PERMISSION = "tax.jurisdiction";
  static final String CATEGORY_PERMISSION = "tax.category";
  static final String RATE_PERMISSION = "tax.rate";
  static final String GROUP_PERMISSION = "tax.group";
  static final String RULE_PERMISSION = "tax.rule";
  static final String EXEMPTION_TYPE_PERMISSION = "tax.exemptionType";

  private final TaxRepository repository = new TaxRepository();
  private final TaxSetupRepository writes = new TaxSetupRepository();
  private final TaxAdminRepository admin = new TaxAdminRepository();
  private final Clock clock;

  public TaxModule(Clock clock) {
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "tax";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions
        .declareEntity(JURISDICTION_PERMISSION, "tax jurisdictions (disabled, never deleted)", Action.READ,
            Action.CREATE, Action.UPDATE)
        .declareEntity(CATEGORY_PERMISSION, "tax categories (disabled, never deleted)", Action.READ, Action.CREATE,
            Action.UPDATE)
        .declareEntity(RATE_PERMISSION, "tax rates (a rate change is a new rate)")
        .declareEntity(GROUP_PERMISSION, "tax groups and the rates they charge")
        .declareEntity(RULE_PERMISSION, "tax rules (which group applies where, to what, when)")
        .declareEntity(EXEMPTION_TYPE_PERMISSION, "tax exemption types (disabled, never deleted)", Action.READ,
            Action.CREATE, Action.UPDATE);
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(TaxJurisdiction.class, TaxCategory.class, TaxRate.class, TaxGroup.class,
        TaxGroupLine.class, TaxRule.class, TaxExemptionType.class);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    serviceRegistry.register(TaxApi.class,
        new TaxService(new LoadTaxRuleSetOperation(repository), new TaxCalculator(),
            new FindTaxCategoryOperation(repository), new FindTaxExemptionOperation(repository),
            new ListTaxExemptionsOperation(repository)));
  }

  /** The tax data of a setup profile, file by file in this order (TaxSetupService). */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    var setup = new TaxSetupService(clock, new FindTaxIdOperation(writes), new CheckTaxRuleOverlapOperation(writes),
        new CreateTaxRowOperation(writes));
    steps.register(SetupStep.of(TaxSetupService.JURISDICTIONS,
            (uow, ctx, row) -> setup.existingCode(uow, ctx, row, Table.JURISDICTION), setup::jurisdiction))
        .register(SetupStep.of(TaxSetupService.CATEGORIES,
            (uow, ctx, row) -> setup.existingCode(uow, ctx, row, Table.CATEGORY), setup::category))
        .register(SetupStep.of(TaxSetupService.RATES,
            (uow, ctx, row) -> setup.existingCode(uow, ctx, row, Table.RATE), setup::rate))
        .register(SetupStep.of(TaxSetupService.GROUPS,
            (uow, ctx, row) -> setup.existingCode(uow, ctx, row, Table.GROUP), setup::group))
        .register(SetupStep.of(TaxSetupService.RULES, setup::existingRule, setup::rule))
        // before customers (AllModules' order): a customer may name one
        .register(new EntitySetupStep("tax-exemption-types", TaxExemptionType.DEF,
            serviceRegistry.get(EntityEndpoints.class), serviceRegistry.get(DocumentEndpoints.class)));
  }

  /** The admin routes (§19.6): generic lists and records, groups as documents with their lines. */
  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    EntityEndpoints crud = serviceRegistry.get(EntityEndpoints.class);
    DocumentEndpoints documents = serviceRegistry.get(DocumentEndpoints.class);
    var inUse = new CheckTaxRowInUseOperation(admin);

    crud.register(routes, "/tax/jurisdictions", TaxJurisdiction.DEF, JURISDICTION_PERMISSION, Action.READ,
        Action.CREATE, Action.UPDATE);
    crud.rules(TaxJurisdiction.DEF, new TaxJurisdictionService(new FindJurisdictionParentOperation(admin)));
    crud.register(routes, "/tax/categories", TaxCategory.DEF, CATEGORY_PERMISSION, Action.READ, Action.CREATE,
        Action.UPDATE);
    crud.register(routes, "/tax/rates", TaxRate.DEF, RATE_PERMISSION);
    crud.rules(TaxRate.DEF, new TaxRateService(inUse));
    crud.layout(TaxRate.DEF, RecordLayout.of(TaxRate.DEF)
        .section("general", 2, TaxRate.CODE, TaxRate.DESCRIPTION, TaxRate.JURISDICTION_ID, TaxRate.TAX_KIND)
        .section("calculation", 2, TaxRate.RATE, TaxRate.IS_COMPOUND, TaxRate.CALCULATION_ORDER,
            TaxRate.RECOVERABLE_PERCENT)
        .section("validity", 2, TaxRate.VALID_FROM_DATE, TaxRate.VALID_TO_DATE, TaxRate.IS_ENABLED));

    documents.register(routes, "/tax/groups", Document.of(TaxGroup.DEF).collection(TaxGroup.LINES_REL)
        .rules(new TaxGroupService(inUse)), GROUP_PERMISSION);
    crud.layout(TaxGroup.DEF, RecordLayout.of(TaxGroup.DEF)
        .section("general", 2, TaxGroup.CODE, TaxGroup.DESCRIPTION, TaxGroup.IS_ENABLED)
        .collection(TaxGroup.LINES_REL, c -> c
            .columns(TaxGroupLine.TAX_RATE_ID, TaxGroupLine.SORT_ORDER, TaxGroupLine.IS_ENABLED).editable()));

    crud.register(routes, "/tax/rules", TaxRule.DEF, RULE_PERMISSION);
    crud.rules(TaxRule.DEF, new TaxRuleService(new CheckTaxRuleOverlapOperation(writes)));

    crud.register(routes, "/tax/exemption-types", TaxExemptionType.DEF, EXEMPTION_TYPE_PERMISSION, Action.READ,
        Action.CREATE, Action.UPDATE);
    crud.layout(TaxExemptionType.DEF, RecordLayout.of(TaxExemptionType.DEF)
        .section("general", 2, TaxExemptionType.CODE, TaxExemptionType.NAME, TaxExemptionType.NUMBER_REQUIRED,
            TaxExemptionType.IS_ENABLED)
        .section("exempt", 2, TaxExemptionType.EXEMPT_GST, TaxExemptionType.EXEMPT_HST, TaxExemptionType.EXEMPT_QST,
            TaxExemptionType.EXEMPT_PST));
  }
}
