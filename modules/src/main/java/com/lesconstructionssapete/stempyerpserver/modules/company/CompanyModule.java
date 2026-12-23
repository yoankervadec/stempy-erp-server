package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.time.Clock;

import com.lesconstructionssapete.stempyerpserver.modules.company.operations.CheckCompanyCodeTakenOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.CheckRateDateTakenOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.CreateCompanyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindBaseCurrencyIdOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindBaseCurrencyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindCompanyIdByCodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindCompanySetupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindCurrencyCodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindExchangeRateOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindLogoOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindPrintSettingsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.SaveLogoOperation;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.CurrencyResolver;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.security.CachedCompanyAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.CompanyAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupProfiles;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceCatalog;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged;

/**
 * The company: its own settings and its exchange rates (docs/ARCHITECTURE.md
 * §25). Both on the generic entity routes:
 *
 * <pre>
 * QUERY /company/companies        GET / PATCH /company/companies/{id}          company.settings.read / .update
 * GET / PUT / DELETE /company/companies/{id}/logo   (CompanyLogoController)     company.settings.read / .update
 * QUERY /company/exchange-rates   GET / PATCH / DELETE .../{id}, POST         company.exchangeRate.*
 * </pre>
 *
 * The companies list holds one row, the request's company. Publishes
 * CompanyApi (base currency, rates, conversion) for the modules after it, and
 * CompanySetupApi, which creates a company from setup profiles (§34).
 *
 * Depends on users (created_by / updated_by relations, the permission cache)
 * and masterdata.currencies (rates point at currencies).
 */
public class CompanyModule implements ERPModule {

  static final String SETTINGS = "company.settings";
  static final String RATES = "company.exchangeRate";

  private final CompanyRepository repository = new CompanyRepository();
  private final FindBaseCurrencyOperation findBaseCurrency = new FindBaseCurrencyOperation(repository);
  private final FindCurrencyCodeOperation findCurrencyCode = new FindCurrencyCodeOperation(repository);
  private final FindLogoOperation findLogo = new FindLogoOperation(repository);
  private final Clock clock;

  public CompanyModule(Clock clock) {
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "company";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions
        .declare(SETTINGS + ".read", "View the company's settings")
        .declare(SETTINGS + ".update", "Change the company's settings")
        .declareEntity(RATES, "exchange rates");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(Company.class, ExchangeRate.class);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    var service = new CompanyApiService(findBaseCurrency, new FindBaseCurrencyIdOperation(repository),
        new FindExchangeRateOperation(repository), findCurrencyCode);
    serviceRegistry.register(CompanyApi.class, service);
    // money fields' currencies (docs/ARCHITECTURE.md §5.4): currencies by id, the company's base currency
    serviceRegistry.register(CurrencyResolver.class, service);
    // what printed pages say about the company: name, logo, address, tax numbers (docs/ARCHITECTURE.md §29)
    serviceRegistry.register(CompanyHeaders.class, new CompanyHeaderService(
        new FindPrintSettingsOperation(repository), findLogo));
    // a new company from the setup profiles it chooses (docs/ARCHITECTURE.md §34)
    serviceRegistry.register(CompanySetupApi.class, new CompanySetupService(
        serviceRegistry.get(UnitOfWorkFactory.class), clock, SetupProfiles.fromClasspath(),
        serviceRegistry.get(CompanySetupSteps.class), serviceRegistry.get(ResourceCatalog.class),
        serviceRegistry.get(PermissionRegistry.class), new CheckCompanyCodeTakenOperation(repository),
        new CreateCompanyOperation(repository, serviceRegistry.get(AuditLog.class)),
        new FindCompanySetupOperation(repository), new FindCompanyIdByCodeOperation(repository)));
  }

  @Override
  public void registerEventHandlers(EventBus eventBus, ServiceRegistry services) {
    // Requests learn the company's default language and time zone through the permission cache: a change
    // to either empties it, once committed (emptied before, a request could reload the old value and keep it).
    if (services.get(CompanyAccess.class) instanceof CachedCompanyAccess cache) {
      eventBus.subscribe(EntityChanged.class, EntityChanged.on(Company.DEF, (uow, e) -> {
        if (e.changed(Company.DEFAULT_LANGUAGE) || e.changed(Company.TIME_ZONE)) {
          uow.afterCommit(cache::invalidateAll);
        }
      }));
    }
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    EntityEndpoints crud = serviceRegistry.get(EntityEndpoints.class);
    crud.register(routes, "/company/companies", Company.DEF, SETTINGS, Action.READ, Action.UPDATE);
    crud.rules(Company.DEF, new CompanySettingsRules());
    crud.layout(Company.DEF, RecordLayout.of(Company.DEF)
        .section("general", 2, Company.CODE, Company.DESCRIPTION, Company.BASE_CURRENCY_CODE,
            Company.DEFAULT_LANGUAGE, Company.TIME_ZONE)
        .section("print", 2, Company.LEGAL_NAME, Company.PHONE, Company.EMAIL, Company.GST_NUMBER,
            Company.QST_NUMBER)
        .section("address", 2, Company.ADDRESS_LINE1, Company.ADDRESS_LINE2, Company.CITY, Company.PROVINCE_CODE,
            Company.POSTAL_CODE, Company.COUNTRY_CODE)
        // the logo: GET / PUT / DELETE /company/companies/{id}/logo, a screen the client builds
        .customTab("logo", "upload", "remove", "hint", "none"));
    new CompanyLogoController(new CompanyLogoService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(PermissionChecker.class), findLogo,
        new SaveLogoOperation(repository, serviceRegistry.get(AuditLog.class)), clock)).register(routes);

    crud.register(routes, "/company/exchange-rates", ExchangeRate.DEF, RATES);
    crud.rules(ExchangeRate.DEF, new ExchangeRateService(findBaseCurrency, findCurrencyCode,
        new CheckRateDateTakenOperation(repository)));
    crud.layout(ExchangeRate.DEF, RecordLayout.of(ExchangeRate.DEF)
        .section("general", 3, ExchangeRate.CURRENCY_ID, ExchangeRate.STARTING_DATE, ExchangeRate.RATE));
  }
}
