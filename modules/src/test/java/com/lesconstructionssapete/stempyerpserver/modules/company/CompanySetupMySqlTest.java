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
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindCompanySetupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupProfiles;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceCatalog;

/**
 * Company setup from profiles (docs/FOUNDATION.md F11): a new company and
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

  @Test
  void aRowAProfileGetsWrongUndoesTheWholeCompanyAndSaysWhere() {
    var services = stack.services();
    var repository = new CompanyRepository();
    CompanySetupApi broken = new CompanySetupService(stack.uowFactory(), Clock.systemUTC(),
        SetupProfiles.fromClasspath("company-setup-broken"), services.get(CompanySetupSteps.class),
        services.get(ResourceCatalog.class), services.get(PermissionRegistry.class),
        new CheckCompanyCodeTakenOperation(repository),
        new CreateCompanyOperation(repository, services.get(AuditLog.class)),
        new FindCompanySetupOperation(repository));

    var e = assertThrows(ValidationFailedException.class,
        () -> broken.create(company("BROKEN"), List.of("broken"), SystemActor.USER_ID));
    FieldError error = e.fieldErrors().getFirst();
    assertEquals("broken/units-of-measure[1].code", error.field());
    assertEquals("INVALID_FORMAT", error.code());
    assertEquals(0, count("SELECT COUNT(*) FROM companies WHERE code = 'BROKEN'"));
    assertEquals(0, count("SELECT COUNT(*) FROM units_of_measure WHERE code = 'BOX'"));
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
      assertTrue(Files.isDirectory(root.resolve(p.name())), p.name() + " has no folder");
      JsonNode description = p.description();
      assertTrue(description.has("fr") && description.has("en"), p.name() + " is described in fr and en");
    }
  }
}
