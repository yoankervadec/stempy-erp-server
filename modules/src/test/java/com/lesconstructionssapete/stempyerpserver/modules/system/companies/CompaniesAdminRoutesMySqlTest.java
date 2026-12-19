package com.lesconstructionssapete.stempyerpserver.modules.system.companies;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * /system/companies and /system/setup-profiles (docs/ARCHITECTURE.md §34.5):
 * an install administrator creates a company from profiles, in the SYSTEM
 * company, then gives it roles with the cross-company assign-role.
 */
class CompaniesAdminRoutesMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final long SYSTEM = SystemActor.COMPANY_ID;
  private static final long ACME = 2;
  private static final long ROOT = 2, SYSREADER = 3, ACMEADMIN = 4;

  private static MySqlTestStack stack;
  private static String root; // SYSTEM's ADMINISTRATOR: every permission there
  private static String sysReader; // a SYSTEM member who may only read users
  private static String acmeAdmin; // ACME's ADMINISTRATOR, which holds system.company.* too, in ACME

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(CompaniesAdminRoutesMySqlTest.class, AuthSettings.defaults(),
        CompaniesAdminRoutesMySqlTest::seed);
    for (String u : List.of("ROOT", "SYSREADER", "ACMEADMIN")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    root = stack.login("ROOT", PASSWORD);
    sysReader = stack.login("SYSREADER", PASSWORD);
    acmeAdmin = stack.login("ACMEADMIN", PASSWORD);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME");
    seed.user(ROOT, "ROOT", "Root", SYSTEM).user(SYSREADER, "SYSREADER", "System reader", SYSTEM)
        .user(ACMEADMIN, "ACMEADMIN", "Acme admin", ACME);
    seed.member(ROOT, SYSTEM).member(SYSREADER, SYSTEM).member(ACMEADMIN, ACME);
    seed.role(SYSTEM, 10, "USER_READER", List.of("users.user.read"));
    // SYSTEM's ADMINISTRATOR is the one the V2 migration seeds, id 1
    seed.assign(ROOT, SYSTEM, 1).assign(SYSREADER, SYSTEM, 10).administrator(ACMEADMIN, ACME);
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body, String token, long company)
      throws Exception {
    return stack.send(method, path, body, token, company);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static String code(HttpResponse<String> r) throws Exception {
    return MySqlTestStack.json(r).get("code").asText();
  }

  private static List<String> fieldErrors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out;
  }

  private static String company(String code, String profiles) {
    return """
        {"code": "%s", "description": "%s inc.", "baseCurrencyCode": "CAD", "defaultLanguage": "en",
         "timeZone": "America/Toronto", "countryCode": "CA", "profiles": %s}""".formatted(code, code, profiles);
  }

  // ---- profiles ----

  @Test
  void theProfilesAreListedBaseFirstWithWhatTheyFill() throws Exception {
    JsonNode data = ok(200, send("GET", CompaniesAdminController.PROFILES, null, root, SYSTEM)).get("data");
    assertEquals("base", data.get(0).get("name").asText());
    assertTrue(data.get(0).get("alwaysApplied").asBoolean());
    List<String> names = new ArrayList<>();
    data.forEach(p -> names.add(p.get("name").asText()));
    assertEquals(List.of("base", "ca-tax", "ca-accounts", "pos", "standard-roles", "units-extended", "store",
        "store-pos", "warehouse", "ca-services", "ca-retail", "ca-wholesale"), names);
    JsonNode tax = data.get(1);
    assertTrue(tax.get("description").asText().length() > 0);
    assertEquals("[]", tax.get("requires").toString());
    assertTrue(tax.get("resources").toString().contains("tax-rates"), tax.toString());
    assertTrue(data.get(0).get("resources").toString().contains("roles"), data.get(0).toString());
  }

  // ---- create, then access ----

  @Test
  void anInstallAdministratorCreatesACompanyThenGivesItsAdministratorRole() throws Exception {
    JsonNode result = ok(201, send("POST", CompaniesAdminController.COMPANIES,
        company("NEWCO", "[\"ca-tax\", \"ca-accounts\"]"), root, SYSTEM));
    long id = result.get("companyId").asLong();
    assertEquals("[\"base\",\"ca-tax\",\"ca-accounts\"]", result.get("profiles").toString());
    assertTrue(result.get("created").asInt() > 0);
    assertEquals(0, result.get("skipped").size());

    // nobody is a member yet; the cross-company action gives the role the base profile made (to someone else:
    // nobody gives themselves permissions, install administrators included)
    ok(200, send("POST", "/access/users/" + ACMEADMIN + "/assign-role",
        "{\"role\": \"ADMINISTRATOR\", \"companies\": [" + id + "]}", root, SYSTEM));
    JsonNode accounts = ok(200, send("QUERY", "/gl/accounts", "{\"limit\": 100}", acmeAdmin, id));
    assertEquals(12, accounts.get("data").size());
  }

  @Test
  void theBodyIsChecked() throws Exception {
    assertEquals(List.of("profiles:INVALID_TYPE"), fieldErrors(send("POST", CompaniesAdminController.COMPANIES,
        company("BADPROFILES", "\"ca-tax\""), root, SYSTEM)));
    assertEquals(List.of("profiles:UNKNOWN_PROFILE"), fieldErrors(send("POST", CompaniesAdminController.COMPANIES,
        company("NOPROFILE", "[\"ca-nope\"]"), root, SYSTEM)));
    assertEquals(List.of("color:UNKNOWN_FIELD"), fieldErrors(send("POST", CompaniesAdminController.COMPANIES,
        company("COLOR", "[]").replace("}", ", \"color\": \"red\"}"), root, SYSTEM)));
  }

  // ---- profiles added later ----

  @Test
  void profilesAreAddedToACompanyInUse() throws Exception {
    long id = ok(201, send("POST", CompaniesAdminController.COMPANIES, company("PLAIN", "[]"), root, SYSTEM))
        .get("companyId").asLong();
    String path = CompaniesAdminController.COMPANIES + "/" + id + "/apply-profiles";

    JsonNode added = ok(200, send("POST", path, "{\"profiles\": [\"ca-accounts\"]}", root, SYSTEM));
    assertEquals(16, added.get("created").asInt()); // 12 accounts, 2 setups, 2 payment methods
    assertTrue(added.get("skipped").toString().contains("base/roles[0]: ADMINISTRATOR"), added.toString());
    assertEquals(0, ok(200, send("POST", path, "{\"profiles\": [\"ca-accounts\"]}", root, SYSTEM))
        .get("created").asInt());

    assertEquals(List.of("extra:UNKNOWN_FIELD", "profiles:REQUIRED"),
        fieldErrors(send("POST", path, "{\"extra\": 1}", root, SYSTEM)));
    assertEquals(List.of("companyId:NOT_A_WORKING_COMPANY"), fieldErrors(send("POST",
        CompaniesAdminController.COMPANIES + "/" + SYSTEM + "/apply-profiles", "{\"profiles\": []}", root, SYSTEM)));
    assertEquals(404, send("POST", CompaniesAdminController.COMPANIES + "/999999/apply-profiles",
        "{\"profiles\": []}", root, SYSTEM).statusCode());
  }

  // ---- who may ----

  @Test
  void onlyInTheSystemCompanyWithThePermissionThere() throws Exception {
    // ACME's ADMINISTRATOR holds every permission, these included, but only in ACME
    HttpResponse<String> r = send("POST", CompaniesAdminController.COMPANIES, company("FROMACME", "[]"), acmeAdmin,
        ACME);
    assertEquals(403, r.statusCode(), r.body());
    assertEquals("SYSTEM_COMPANY_REQUIRED", code(r));
    assertEquals("SYSTEM_COMPANY_REQUIRED", code(send("GET", CompaniesAdminController.PROFILES, null, acmeAdmin,
        ACME)));
    assertEquals("SYSTEM_COMPANY_REQUIRED", code(send("POST", CompaniesAdminController.COMPANIES + "/" + ACME
        + "/apply-profiles", "{\"profiles\": []}", acmeAdmin, ACME)));

    // a SYSTEM member without them
    r = send("POST", CompaniesAdminController.COMPANIES, company("FROMREADER", "[]"), sysReader, SYSTEM);
    assertEquals(403, r.statusCode(), r.body());
    assertEquals("PERMISSION_DENIED", code(r));
    assertEquals(403, send("GET", CompaniesAdminController.PROFILES, null, sysReader, SYSTEM).statusCode());
    assertEquals(403, send("POST", CompaniesAdminController.COMPANIES + "/" + ACME + "/apply-profiles",
        "{\"profiles\": []}", sysReader, SYSTEM).statusCode());
  }
}
