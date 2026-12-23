package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Objects;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository.SetupSettings;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.CheckCompanyCodeTakenOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.CreateCompanyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindCompanyIdByCodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindCompanySetupOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ErpException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupContext;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupProfiles;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupProfiles.Profile;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceCatalog;

/**
 * CompanySetupApi (docs/ARCHITECTURE.md §34). Resource by resource in the
 * steps' order (module order, which is dependency order), each resource's
 * rows from every profile in the profiles' order, so a row may refer to any
 * row of an earlier resource whatever profile it came from.
 *
 * The company's base currency is a row of the currencies resource the setup
 * adds itself, named in the company's language, unless a profile lists it.
 *
 * Setup only adds: a row the company already has (SetupStep.existing) is
 * skipped and reported, so applying profiles to a company in use, or a row
 * two profiles share, changes nothing that is there.
 */
public class CompanySetupService implements CompanySetupApi {

  /** The resource the base currency is added to (CurrenciesModule's). */
  static final String CURRENCIES = "currencies";

  private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

  private final UnitOfWorkFactory uowFactory;
  private final Clock clock;
  private final SetupProfiles profiles;
  private final CompanySetupSteps steps;
  private final ResourceCatalog catalog;
  private final PermissionRegistry permissions;
  private final CheckCompanyCodeTakenOperation codeTaken;
  private final CreateCompanyOperation createCompany;
  private final FindCompanySetupOperation findCompany;
  private final FindCompanyIdByCodeOperation findCompanyId;

  public CompanySetupService(UnitOfWorkFactory uowFactory, Clock clock, SetupProfiles profiles,
      CompanySetupSteps steps, ResourceCatalog catalog, PermissionRegistry permissions,
      CheckCompanyCodeTakenOperation codeTaken, CreateCompanyOperation createCompany,
      FindCompanySetupOperation findCompany, FindCompanyIdByCodeOperation findCompanyId) {
    this.uowFactory = Objects.requireNonNull(uowFactory, "uowFactory");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.profiles = Objects.requireNonNull(profiles, "profiles");
    this.steps = Objects.requireNonNull(steps, "steps");
    this.catalog = Objects.requireNonNull(catalog, "catalog");
    this.permissions = Objects.requireNonNull(permissions, "permissions");
    this.codeTaken = codeTaken;
    this.createCompany = createCompany;
    this.findCompany = findCompany;
    this.findCompanyId = findCompanyId;
  }

  @Override
  public SetupProfiles profiles() {
    return profiles;
  }

  @Override
  public Result create(JsonNode company, List<String> chosen, long userId) {
    requireResources();
    CompanyForm.NewCompany c = CompanyForm.parse(company);
    List<Profile> applied = profiles.resolve(chosen);
    String requestId = requestId();
    return uowFactory.execute(uow -> {
      if (codeTaken.execute(uow, c.code())) {
        throw ValidationFailedException.field("code", "ALREADY_EXISTS", "is already used");
      }
      long id = createCompany.execute(uow, new CreateCompanyOperation.Input(c, userId, requestId, clock.instant()));
      return apply(uow, id, new SetupSettings(c.code(), c.baseCurrencyCode(), c.defaultLanguage(), c.timeZone()),
          applied, userId, requestId);
    });
  }

  @Override
  public Result apply(String companyCode, List<String> chosen, long userId) {
    long companyId = uowFactory.executeReadOnly(uow -> findCompanyId.execute(uow, companyCode))
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Company " + companyCode + " not found"));
    return apply(companyId, chosen, userId);
  }

  @Override
  public Result apply(long companyId, List<String> chosen, long userId) {
    requireResources();
    if (companyId == SystemActor.COMPANY_ID) {
      throw ValidationFailedException.field("companyId", "NOT_A_WORKING_COMPANY",
          "the SYSTEM company has no books to set up");
    }
    List<Profile> applied = profiles.resolve(chosen);
    String requestId = requestId();
    return uowFactory.execute(uow -> {
      SetupSettings company = findCompany.execute(uow, companyId)
          .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Company " + companyId + " not found"));
      return apply(uow, companyId, company, applied, userId, requestId);
    });
  }

  private Result apply(UnitOfWork uow, long companyId, SetupSettings company, List<Profile> applied, long userId,
      String requestId) {
    Language language = Language.fromCode(company.defaultLanguage()).orElse(Language.DEFAULT);
    ZoneId zone = ZoneId.of(company.timeZone());
    SetupContext ctx = new SetupContext(new RequestContext(requestId, userId, companyId, permissions.names(),
        language, zone, zone, LocalDate.now(clock.withZone(zone)), null));
    int created = 0;
    List<String> skipped = new ArrayList<>();
    for (SetupStep step : steps.all()) {
      List<Located> rows = new ArrayList<>();
      for (Profile p : applied) {
        List<ObjectNode> fileRows = profiles.rows(p, step.resource(), language);
        for (int i = 0; i < fileRows.size(); i++) {
          rows.add(new Located(p.name() + "/" + step.resource() + "[" + i + "]", fileRows.get(i)));
        }
      }
      if (step.resource().equals(CURRENCIES) && rows.stream()
          .noneMatch(r -> company.baseCurrencyCode().equals(r.row().path("code").asText()))) {
        rows.addFirst(new Located("baseCurrencyCode", baseCurrency(company.baseCurrencyCode(), language)));
      }
      for (Located r : rows) {
        try {
          Optional<String> existing = step.existing(uow, ctx, r.row());
          if (existing.isPresent()) {
            skipped.add(r.at() + ": " + existing.get());
            continue;
          }
          step.create(uow, ctx, r.row());
          created++;
        } catch (ValidationFailedException e) {
          throw located(r.at(), e);
        } catch (ErpException e) {
          throw ValidationFailedException.field(r.at(), e.code(), e.getMessage(), e.params());
        }
      }
    }
    return new Result(companyId, applied.stream().map(Profile::name).toList(), created, skipped, ctx.warnings());
  }

  /** The base currency's row: its ISO code, named in the company's language. */
  private static ObjectNode baseCurrency(String code, Language language) {
    String name = java.util.Currency.getInstance(code).getDisplayName(Locale.forLanguageTag(language.code()));
    ObjectNode row = NODES.objectNode();
    row.put("code", code);
    row.put("name", name.isEmpty() ? code : Character.toUpperCase(name.charAt(0)) + name.substring(1));
    return row;
  }

  /** {@code e}'s errors, each field named after the profile row it is in. */
  private static ValidationFailedException located(String at, ValidationFailedException e) {
    List<FieldError> errors = e.fieldErrors().stream()
        .map(fe -> new FieldError(fe.field() == null || fe.field().isEmpty() ? at : at + "." + fe.field(),
            fe.code(), fe.message(), fe.params()))
        .toList();
    if (errors.isEmpty()) {
      errors = List.of(new FieldError(at, e.code(), e.getMessage()));
    }
    return new ValidationFailedException("A setup profile row was refused", errors);
  }

  private void requireResources() {
    if (!catalog.isFrozen()) {
      throw new IllegalStateException("Routes aren't registered, so the resources' rules aren't known: start the "
          + "web server or call ModuleHost.registerResources() first");
    }
  }

  private static String requestId() {
    return "company-setup-" + UUID.randomUUID();
  }

  private record Located(String at, ObjectNode row) {
  }
}
