package com.lesconstructionssapete.stempyerpserver.modules.company;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.CheckCompanyCodeTakenOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.CreateCompanyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindCompanyIdByCodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindCompanySetupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupProfiles;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceCatalog;

/**
 * Company setup from profiles (docs/ARCHITECTURE.md §34): a new company and
 * what each shipped profile gives it, all in one transaction. That the
 * companies the profiles make can post invoices and journals is what the
 * sales and inventory tests do: their companies are built the same way.
 */
class CompanySetupMySqlTest {

  private static MySqlTestStack stack;
  private static CompanySetupApi setup;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(CompanySetupMySqlTest.class, AuthSettings.defaults(), seed -> {
    });
    setup = stack.services().get(CompanySetupApi.class);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static ObjectNode company(String code, Object... more) {
    Map<String, Object> fields = new HashMap<>(Map.of("code", code, "baseCurrencyCode", "CAD",
        "defaultLanguage", "en", "timeZone", "America/Toronto", "countryCode", "CA"));
    for (int i = 0; i < more.length; i += 2) {
      fields.put((String) more[i], more[i + 1]);
    }
    return JsonMapperFactory.newObjectMapper().valueToTree(fields);
  }

  private static long count(String sql, Object... params) {
    UnitOfWorkFactory uow = stack.uowFactory();
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, sql, rs -> rs.getLong(1), params).orElseThrow());
  }

  private static String text(String sql, Object... params) {
    UnitOfWorkFactory uow = stack.uowFactory();
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, sql, rs -> rs.getString(1), params).orElseThrow());
  }

  private static List<String> texts(String sql, Object... params) {
    UnitOfWorkFactory uow = stack.uowFactory();
    return uow.executeReadOnly(u -> Jdbc.queryList(u, sql, rs -> rs.getString(1), params));
  }

  private static Map<String, String> fieldErrors(ValidationFailedException e) {
    Map<String, String> out = new HashMap<>();
    e.fieldErrors().forEach(f -> out.put(f.field(), f.code()));
    return out;
  }

  // ---- what each profile gives ----

  @Test
  void aCompanyIsCreatedWithEveryProfileItChoseBaseFirst() {
    CompanySetupApi.Result r = setup.create(company("FULL", "description", "Full Co."),
        List.of("ca-accounts", "ca-tax"), SystemActor.USER_ID);
    long id = r.companyId();

    assertEquals(List.of("base", "ca-accounts", "ca-tax"), r.profiles());
    assertEquals(List.of(), r.warnings());
    assertEquals("FULL", text("SELECT code FROM companies WHERE id = ?", id));
    assertEquals(1, count("SELECT COUNT(*) FROM audit_log WHERE company_id = ? AND entity = 'company'"
        + " AND entity_id = ? AND action = 'CREATED'", id, id));
    // base: the administrator role, the base currency (named in the company's language), units
    assertEquals(1, count("SELECT COUNT(*) FROM roles WHERE company_id = ? AND code = 'ADMINISTRATOR'", id));
    assertEquals("Canadian Dollar", text("SELECT name FROM currencies WHERE company_id = ? AND code = 'CAD'", id));
    assertEquals("Unit", text("SELECT description FROM units_of_measure WHERE company_id = ? AND code = 'UN'", id));
    // ca-tax and ca-accounts
    assertTrue(count("SELECT COUNT(*) FROM tax_rules WHERE company_id = ?", id) > 0);
    assertEquals(12, count("SELECT COUNT(*) FROM gl_accounts WHERE company_id = ?", id));
    assertEquals(1, count("SELECT COUNT(*) FROM sales_setup WHERE company_id = ?", id));
    assertEquals(1, count("SELECT COUNT(*) FROM inventory_setup WHERE company_id = ?", id));
  }

  @Test
  void thePosProfileSetsUpThePosOnTheChartOfAccounts() {
    CompanySetupApi.Result r = setup.create(company("POSCO"), List.of("pos"), SystemActor.USER_ID);
    long id = r.companyId();

    assertEquals(List.of("base", "ca-accounts", "pos"), r.profiles(), "pos requires ca-accounts");
    assertEquals(List.of(), r.warnings());
    assertEquals(19, count("SELECT COUNT(*) FROM gl_accounts WHERE company_id = ?", id));
    assertEquals(1, count("SELECT COUNT(*) FROM pos_setup WHERE company_id = ?", id));
    assertEquals(6, count("SELECT COUNT(*) FROM tender_types WHERE company_id = ?", id));
    assertEquals(1, count("SELECT COUNT(*) FROM pos_roles WHERE company_id = ? AND code = 'SUPERVISOR'"
        + " AND all_permissions", id));
    assertEquals(1, count("SELECT COUNT(*) FROM pos_role_permissions p JOIN pos_roles r ON r.id = p.pos_role_id"
        + " WHERE r.company_id = ? AND r.code = 'CASHIER' AND p.permission = 'pos.sale.make'", id));
  }

  @Test
  void theStandardRolesAreGivenTheirPermissionsExpanded() {
    CompanySetupApi.Result r = setup.create(company("ROLESCO"), List.of("standard-roles"), SystemActor.USER_ID);
    long id = r.companyId();

    assertEquals(List.of(), r.warnings());
    assertEquals(11, count("SELECT COUNT(*) FROM roles WHERE company_id = ?", id)); // ADMINISTRATOR and ten
    assertEquals(0, count("SELECT COUNT(*) FROM role_permissions WHERE company_id = ? AND permission LIKE '%*%'", id));
    String accountant = "SELECT COUNT(*) FROM role_permissions p JOIN roles r ON r.id = p.role_id"
        + " WHERE r.company_id = ? AND r.code = 'ACCOUNTANT' AND p.permission = ?";
    assertEquals(1, count(accountant, id, "gl.journal.post"));
    assertEquals(0, count(accountant, id, "gl.period.reopen"));
    assertEquals(0, count("SELECT COUNT(*) FROM role_permissions p JOIN roles r ON r.id = p.role_id"
        + " WHERE r.company_id = ? AND r.code = 'AUDITOR' AND p.permission NOT LIKE '%.read'", id));
  }

  @Test
  void aPatternOrNameThatCantBeGivenIsLeftOutWithAWarning() {
    CompanySetupApi.Result r = onTestProfiles().create(company("PATTERNS"), List.of("patterns"),
        SystemActor.USER_ID);
    long id = r.companyId();

    assertEquals(List.of("role GL_READER: no module declares permission gl.nope.read",
        "role GL_READER: pos.sale.make is a POS permission, left out",
        "role GL_READER: nope.*.read matches no permission"), r.warnings());
    assertEquals(List.of("gl.account.read", "gl.dimension.read", "gl.journal.read", "gl.period.read"),
        texts("SELECT p.permission FROM role_permissions p JOIN roles r ON r.id = p.role_id"
            + " WHERE r.company_id = ? AND r.code = 'GL_READER' ORDER BY p.permission", id));
  }

  @Test
  void theRetailBundleSetsUpAStoreAtThePos() {
    CompanySetupApi.Result r = setup.create(company("RETAILCO"), List.of("ca-retail"), SystemActor.USER_ID);
    long id = r.companyId();

    assertEquals(List.of("base", "ca-tax", "ca-accounts", "units-extended", "store", "pos", "store-pos",
        "standard-roles", "ca-retail"), r.profiles());
    assertEquals(List.of(), r.warnings());
    assertTrue(count("SELECT COUNT(*) FROM units_of_measure WHERE company_id = ?", id) > 30);
    assertEquals("Main store", text("SELECT name FROM sites WHERE company_id = ? AND code = 'MAIN'", id));
    assertEquals(4, count("SELECT COUNT(*) FROM locations l JOIN sites s ON s.id = l.site_id"
        + " WHERE s.company_id = ? AND s.code = 'MAIN'", id));
    assertEquals("MAIN", text("SELECT l.code FROM sites s JOIN locations l ON l.id = s.default_location_id"
        + " WHERE s.company_id = ? AND s.code = 'MAIN'", id));
    assertEquals(0, count("SELECT COUNT(*) FROM locations WHERE company_id = ? AND code = 'MAIN-RECV'"
        + " AND is_sellable", id), "a receiving location is never sellable");
    assertEquals("WALKIN", text("SELECT c.customer_no FROM pos_stores p JOIN customers c"
        + " ON c.id = p.walk_in_customer_id JOIN sites s ON s.id = p.site_id"
        + " WHERE p.company_id = ? AND p.code = 'MAIN' AND s.code = 'MAIN'", id));
    assertEquals(1, count("SELECT COUNT(*) FROM audit_log WHERE company_id = ? AND entity = 'site'"
        + " AND action = 'UPDATED'", id), "the default location is set by an ordinary change");

    // again: the site is skipped whole, its locations with it
    CompanySetupApi.Result again = setup.apply(id, List.of("ca-retail"), SystemActor.USER_ID);
    assertEquals(0, again.created());
    assertTrue(again.skipped().contains("store/sites[0]: MAIN"), again.skipped().toString());
    assertTrue(again.skipped().contains("store-pos/pos-stores[0]: MAIN"), again.skipped().toString());
  }

  @Test
  void theWholesaleAndServicesBundlesStandAlone() {
    CompanySetupApi.Result wholesale = setup.create(company("WHOLESALECO"), List.of("ca-wholesale"),
        SystemActor.USER_ID);
    assertEquals(List.of(), wholesale.warnings());
    assertEquals("WAREHOUSE", text("SELECT kind FROM sites WHERE company_id = ? AND code = 'WH'",
        wholesale.companyId()));
    assertEquals(0, count("SELECT COUNT(*) FROM pos_stores WHERE company_id = ?", wholesale.companyId()));

    CompanySetupApi.Result services = setup.create(company("SERVICESCO"), List.of("ca-services"),
        SystemActor.USER_ID);
    assertEquals(List.of(), services.warnings());
    assertEquals(0, count("SELECT COUNT(*) FROM sites WHERE company_id = ?", services.companyId()));
    assertEquals(11, count("SELECT COUNT(*) FROM roles WHERE company_id = ?", services.companyId()));
  }

  @Test
  void aSitesLocationOrDefaultThatIsWrongSaysWhere() {
    CompanySetupApi profiles = onTestProfiles();
    var e = assertThrows(ValidationFailedException.class,
        () -> profiles.create(company("BADLOC"), List.of("bad-location"), SystemActor.USER_ID));
    assertEquals(Map.of("bad-location/sites[0].locations[1].purpose", "INVALID_VALUE"), fieldErrors(e));
    e = assertThrows(ValidationFailedException.class,
        () -> profiles.create(company("BADDEFAULT"), List.of("bad-default"), SystemActor.USER_ID));
    assertEquals(Map.of("bad-default/sites[0].defaultLocationId", "INVALID_REFERENCE"), fieldErrors(e));
    assertEquals(0, count("SELECT COUNT(*) FROM companies WHERE code IN ('BADLOC', 'BADDEFAULT')"));
  }

  @Test
  void eachProfileStandsAlone() {
    long base = setup.create(company("BASEONLY", "baseCurrencyCode", "USD", "defaultLanguage", "fr"), List.of(),
        SystemActor.USER_ID).companyId();
    assertEquals("Dollar des États-Unis", text("SELECT name FROM currencies WHERE company_id = ?", base));
    assertEquals(1, count("SELECT COUNT(*) FROM currencies WHERE company_id = ?", base)); // its base currency only
    assertEquals("Unité", text("SELECT description FROM units_of_measure WHERE company_id = ? AND code = 'UN'",
        base));
    assertEquals(0, count("SELECT COUNT(*) FROM tax_rules WHERE company_id = ?", base));
    assertEquals(0, count("SELECT COUNT(*) FROM gl_accounts WHERE company_id = ?", base));

    long tax = setup.create(company("TAXONLY"), List.of("ca-tax"), SystemActor.USER_ID).companyId();
    assertTrue(count("SELECT COUNT(*) FROM tax_rates WHERE company_id = ?", tax) > 0);
    assertEquals(0, count("SELECT COUNT(*) FROM gl_accounts WHERE company_id = ?", tax));

    long accounts = setup.create(company("ACCOUNTSONLY"), List.of("ca-accounts"), SystemActor.USER_ID)
        .companyId();
    assertEquals(12, count("SELECT COUNT(*) FROM gl_accounts WHERE company_id = ?", accounts));
    assertEquals(0, count("SELECT COUNT(*) FROM tax_rates WHERE company_id = ?", accounts));
  }

  // ---- what is refused ----

  @Test
  void theCompanysFieldsAreChecked() {
    var e = assertThrows(ValidationFailedException.class, () -> setup.create(company("bad code",
        "baseCurrencyCode", "XXY", "defaultLanguage", "de", "timeZone", "Mars/Base", "countryCode", "ZZ",
        "color", "red"), List.of(), SystemActor.USER_ID));
    assertEquals(Map.of("code", "INVALID_FORMAT", "baseCurrencyCode", "UNKNOWN_CURRENCY",
        "defaultLanguage", "INVALID_VALUE", "timeZone", "UNKNOWN_TIME_ZONE", "countryCode", "INVALID_VALUE",
        "color", "UNKNOWN_FIELD"), fieldErrors(e));

    setup.create(company("TAKEN"), List.of(), SystemActor.USER_ID);
    e = assertThrows(ValidationFailedException.class,
        () -> setup.create(company("TAKEN"), List.of(), SystemActor.USER_ID));
    assertEquals(Map.of("code", "ALREADY_EXISTS"), fieldErrors(e));
    e = assertThrows(ValidationFailedException.class,
        () -> setup.create(company("NOPROFILE"), List.of("ca-nope"), SystemActor.USER_ID));
    assertEquals(Map.of("profiles", "UNKNOWN_PROFILE"), fieldErrors(e));
    assertEquals(0, count("SELECT COUNT(*) FROM companies WHERE code = 'NOPROFILE'"));
  }

  /** The service on the test profiles of src/test/resources/company-setup-test. */
  private static CompanySetupApi onTestProfiles() {
    var services = stack.services();
    var repository = new CompanyRepository();
    return new CompanySetupService(stack.uowFactory(), Clock.systemUTC(),
        SetupProfiles.fromClasspath("company-setup-test"), services.get(CompanySetupSteps.class),
        services.get(ResourceCatalog.class), services.get(PermissionRegistry.class),
        new CheckCompanyCodeTakenOperation(repository),
        new CreateCompanyOperation(repository, services.get(AuditLog.class)),
        new FindCompanySetupOperation(repository), new FindCompanyIdByCodeOperation(repository));
  }

  @Test
  void aRowAProfileGetsWrongUndoesTheWholeCompanyAndSaysWhere() {
    CompanySetupApi broken = onTestProfiles();

    var e = assertThrows(ValidationFailedException.class,
        () -> broken.create(company("BROKEN"), List.of("broken"), SystemActor.USER_ID));
    FieldError error = e.fieldErrors().getFirst();
    assertEquals("broken/units-of-measure[1].code", error.field());
    assertEquals("INVALID_FORMAT", error.code());
    assertEquals(0, count("SELECT COUNT(*) FROM companies WHERE code = 'BROKEN'"));
    assertEquals(0, count("SELECT COUNT(*) FROM units_of_measure WHERE code = 'BROKENOK'"));
  }

  // ---- a company in use ----

  @Test
  void profilesAddedLaterAddWhatIsMissingAndChangeNothingThere() {
    CompanySetupApi.Result first = setup.create(company("LATER"), List.of(), SystemActor.USER_ID);
    long id = first.companyId();
    assertEquals(List.of(), first.skipped());
    // the company makes base's data its own
    stack.uowFactory().run(u -> Jdbc.update(u,
        "UPDATE units_of_measure SET description = 'Each' WHERE company_id = ? AND code = 'UN'", id));

    CompanySetupApi.Result tax = setup.apply(id, List.of("ca-tax"), SystemActor.USER_ID);
    assertEquals(List.of("base", "ca-tax"), tax.profiles());
    assertTrue(tax.created() > 0);
    assertTrue(tax.skipped().contains("base/roles[0]: ADMINISTRATOR"), tax.skipped().toString());
    assertTrue(tax.skipped().contains("base/units-of-measure[0]: UN"), tax.skipped().toString());
    assertTrue(tax.skipped().contains("baseCurrencyCode: CAD"), tax.skipped().toString());
    assertEquals("Each", text("SELECT description FROM units_of_measure WHERE company_id = ? AND code = 'UN'", id));
    long rules = count("SELECT COUNT(*) FROM tax_rules WHERE company_id = ?", id);

    // again, the company named by its code: nothing new, every row reported, the rules included
    // (by jurisdiction, category and dates)
    CompanySetupApi.Result again = setup.apply("LATER", List.of("ca-tax"), SystemActor.USER_ID);
    assertEquals(id, again.companyId());
    assertEquals(0, again.created());
    assertEquals(tax.created() + tax.skipped().size(), again.skipped().size());
    assertEquals(rules, count("SELECT COUNT(*) FROM tax_rules WHERE company_id = ?", id));

    // accounts and the one-row setups, then once more
    CompanySetupApi.Result accounts = setup.apply(id, List.of("ca-accounts"), SystemActor.USER_ID);
    assertEquals(16, accounts.created()); // 12 accounts, the sales and the inventory setup, 2 payment methods
    CompanySetupApi.Result twice = setup.apply(id, List.of("ca-accounts"), SystemActor.USER_ID);
    assertEquals(0, twice.created());
    assertTrue(twice.skipped().contains("ca-accounts/sales-setup[0]: salesSetup"), twice.skipped().toString());
    assertTrue(twice.skipped().contains("ca-accounts/gl-accounts[0]: 1010"), twice.skipped().toString());
  }

  @Test
  void onlyAWorkingCompanyThatExistsIsSetUp() {
    var e = assertThrows(ValidationFailedException.class,
        () -> setup.apply(SystemActor.COMPANY_ID, List.of(), SystemActor.USER_ID));
    assertEquals(Map.of("companyId", "NOT_A_WORKING_COMPANY"), fieldErrors(e));
    assertThrows(ResourceNotFoundException.class, () -> setup.apply(999_999, List.of(), SystemActor.USER_ID));
    assertThrows(ResourceNotFoundException.class, () -> setup.apply("NOPE", List.of(), SystemActor.USER_ID));
    assertThrows(ResourceNotFoundException.class,
        () -> setup.apply(text("SELECT code FROM companies WHERE id = ?", SystemActor.COMPANY_ID), List.of(),
            SystemActor.USER_ID));
  }

  @Test
  void aProfileMayDefineNumberSeries() {
    CompanySetupApi withSeries = onTestProfiles();
    CompanySetupApi.Result r = withSeries.create(company("SERIES", "defaultLanguage", "fr"), List.of("series"),
        SystemActor.USER_ID);
    long id = r.companyId();
    assertEquals("W-{SEQ:6}", text("SELECT pattern FROM number_series WHERE company_id = ? AND code = 'WEB'", id));
    assertEquals("Boutique en ligne",
        text("SELECT description FROM number_series WHERE company_id = ? AND code = 'WEB'", id));
    assertEquals(1, count("SELECT COUNT(*) FROM number_series WHERE company_id = ? AND is_default", id));
    assertEquals(List.of("series/number-series[0]: sales.invoice/WEB"),
        withSeries.apply(id, List.of("series"), SystemActor.USER_ID).skipped().stream()
            .filter(s -> s.startsWith("series/")).toList());
  }

  // ---- the shipped profiles ----

  @Test
  void everyProfileFileIsForASetupStepAndEveryFolderAProfile() throws IOException, URISyntaxException {
    CompanySetupSteps steps = stack.services().get(CompanySetupSteps.class);
    SetupProfiles profiles = setup.profiles();
    Path root = Path.of(getClass().getClassLoader().getResource(SetupProfiles.ROOT).toURI());
    List<String> problems = new ArrayList<>();
    try (Stream<Path> folders = Files.list(root)) {
      for (Path folder : folders.filter(Files::isDirectory).toList()) {
        String profile = folder.getFileName().toString();
        if (profiles.find(profile).isEmpty()) {
          problems.add(profile + ": not in profiles.json");
        }
        try (Stream<Path> files = Files.list(folder)) {
          for (Path file : files.toList()) {
            String name = file.getFileName().toString();
            if (!name.endsWith(".json") || steps.find(name.substring(0, name.length() - 5)).isEmpty()) {
              problems.add(profile + "/" + name + ": no setup step");
            }
          }
        }
      }
    }
    assertEquals(List.of(), problems);
    for (SetupProfiles.Profile p : profiles.all()) {
      // a bundle has no files of its own, only what it requires
      assertTrue(Files.isDirectory(root.resolve(p.name())) || !p.requires().isEmpty(),
          p.name() + " has no folder and requires nothing");
      JsonNode description = p.description();
      assertTrue(description.has("fr") && description.has("en"), p.name() + " is described in fr and en");
    }
  }
}
