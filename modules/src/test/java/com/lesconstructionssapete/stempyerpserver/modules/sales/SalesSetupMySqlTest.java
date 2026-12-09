package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;

/**
 * The sales posting setup (docs/ARCHITECTURE.md §28.6) against MySQL: one per
 * company, accounts that take postings, each category once, warnings for
 * unexpected account types and receivables open to manual entries.
 */
class SalesSetupMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String SETUP = SalesModule.SETUP_PATH;

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin; // U1: ADMINISTRATOR of ACME (company 1)
  private static String reader; // U2: sales.setup.read in ACME
  private static String other; // U3: ADMINISTRATOR of OTHER (company 2)

  // ACME's accounts and categories, created through the API
  private static long receivables, manualReceivables, revenue, services, expense, heading, disabled, gst, qst;
  private static long otherCompanysRevenue;
  private static long hardware, labour;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SalesSetupMySqlTest.class, AuthSettings.defaults(), SalesSetupMySqlTest::seed);
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    other = stack.login("U3", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());

    heading = account(admin, "1000", "ASSET", ",\"isHeading\":true");
    receivables = account(admin, "1200", "ASSET", ",\"manualPosting\":false");
    manualReceivables = account(admin, "1210", "ASSET", "");
    gst = account(admin, "2310", "LIABILITY", ",\"manualPosting\":false");
    qst = account(admin, "2320", "LIABILITY", ",\"manualPosting\":false");
    revenue = account(admin, "4000", "REVENUE", "");
    services = account(admin, "4100", "REVENUE", "");
    disabled = account(admin, "4900", "REVENUE", ",\"isEnabled\":false");
    expense = account(admin, "5000", "EXPENSE", "");
    otherCompanysRevenue = account(other, "4000", "REVENUE", "");
    hardware = category("HW", "Hardware");
    labour = category("LAB", "Labour");
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  @BeforeEach
  @SuppressWarnings("unused")
  void noSetup() {
    uow.run(u -> {
      Jdbc.update(u, "DELETE FROM sales_category_accounts");
      Jdbc.update(u, "DELETE FROM sales_setup");
    });
  }

  private static void seed(Statement st) throws SQLException {
    st.execute("INSERT INTO companies (id, code, is_enabled, version, base_currency_code, default_language, time_zone, created_at, updated_at, country_code) VALUES (1, 'ACME', TRUE, 0, 'CAD', 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA'), (2, 'OTHER', TRUE, 0, 'CAD', 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA')");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'U1', 'Admin', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 1, 'U2', 'Reader', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (3, 2, 'U3', 'Other admin', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES (1, 1, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP()), (3, 2, TRUE, UTC_TIMESTAMP())");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (11, 'SALES_READER', 'Reader', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("INSERT INTO role_permissions (role_id, permission) VALUES (11, 'sales.setup.read')");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at)
        SELECT u.id, u.c, r.id, UTC_TIMESTAMP() FROM roles r, (SELECT 1 AS id, 1 AS c UNION SELECT 3, 2) u
        WHERE r.code = 'ADMINISTRATOR'""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES (2, 1, 11, UTC_TIMESTAMP())");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static long account(String token, String no, String type, String more) throws Exception {
    return ok(201, send("POST", "/gl/accounts", "{\"accountNo\":\"%s\",\"name\":\"Account %s\",\"accountType\":\"%s\"%s}"
        .formatted(no, no, type, more), token)).get("id").asLong();
  }

  private static long category(String code, String description) throws Exception {
    return ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"%s\",\"description\":\"%s\"}".formatted(code, description), admin)).get("id").asLong();
  }

  /** A complete setup: receivables, revenue, GST and QST, labour to its own revenue account. */
  private static String complete() {
    return """
        {"receivablesAccountId": %d, "revenueAccountId": %d, "gstAccountId": %d, "qstAccountId": %d,
         "categoryAccounts": [{"productCategoryId": %d, "revenueAccountId": %d}]}"""
        .formatted(receivables, revenue, gst, qst, labour, services);
  }

  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    return codes(MySqlTestStack.json(r).get("errors"));
  }

  private static List<String> codes(JsonNode problems) {
    List<String> out = new ArrayList<>();
    problems.forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out.stream().sorted().toList();
  }

  // ---- tests ----

  @Test
  void aSetupNamesItsAccountsAndRevenueByCategory() throws Exception {
    HttpResponse<String> r = send("POST", SETUP, complete(), admin);
    JsonNode setup = ok(201, r);
    long id = setup.get("id").asLong();

    assertEquals(receivables, setup.get("receivablesAccountId").asLong());
    assertTrue(setup.get("hstAccountId").isNull()); // not needed in Quebec: posting asks only for what it uses
    assertEquals("1200", setup.get("_refs").get("receivablesAccountId").get("title").asText());
    JsonNode line = setup.get("categoryAccounts").get(0);
    assertEquals(labour, line.get("productCategoryId").asLong());
    assertEquals("4100", line.get("_refs").get("revenueAccountId").get("title").asText());
    assertEquals(setup, ok(200, send("GET", SETUP + "/" + id, null, admin)));
    // the client finds it with QUERY: one row per company
    assertEquals(1, ok(200, send("QUERY", SETUP, "{}", admin)).get("data").size());

    JsonNode changed = ok(200, send("PATCH", SETUP + "/" + id, """
        {"version": 0, "categoryAccounts": [{"id": %d, "revenueAccountId": %d},
                                           {"productCategoryId": %d, "revenueAccountId": %d}]}"""
        .formatted(line.get("id").asLong(), revenue, hardware, services), admin));
    assertEquals(1, changed.get("version").asInt());
    assertEquals(2, changed.get("categoryAccounts").size());
    assertEquals(revenue, changed.get("categoryAccounts").get(0).get("revenueAccountId").asLong());
  }

  @Test
  void aCompanyHasOneSetupAndMayStartAgainAfterDeletingIt() throws Exception {
    long id = ok(201, send("POST", SETUP, complete(), admin)).get("id").asLong();

    HttpResponse<String> second = send("POST", SETUP, "{}", admin);
    assertEquals(409, second.statusCode(), second.body());
    assertEquals("SALES_SETUP_EXISTS", MySqlTestStack.json(second).get("code").asText());
    ok(201, send("POST", SETUP, "{}", other)); // another company has its own

    assertEquals(204, send("DELETE", SETUP + "/" + id + "?version=0", null, admin).statusCode());
    ok(201, send("POST", SETUP, "{}", admin));
  }

  @Test
  void everyAccountMustTakePostingsInTheCompany() throws Exception {
    assertEquals(List.of("categoryAccounts[0].revenueAccountId:ACCOUNT_DISABLED",
        "receivablesAccountId:HEADING_ACCOUNT"), errors(send("POST", SETUP, """
            {"receivablesAccountId": %d,
             "categoryAccounts": [{"productCategoryId": %d, "revenueAccountId": %d}]}"""
            .formatted(heading, labour, disabled), admin)));
    assertEquals(List.of("revenueAccountId:INVALID_REFERENCE"),
        errors(send("POST", SETUP, "{\"revenueAccountId\": %d}".formatted(otherCompanysRevenue), admin)));
    assertEquals(List.of("gstAccountId:INVALID_REFERENCE"),
        errors(send("POST", SETUP, "{\"gstAccountId\": 999999}", admin)));
    assertEquals(0, ok(200, send("QUERY", SETUP, "{}", admin)).get("data").size());
  }

  @Test
  void eachCategoryHasOneRevenueAccount() throws Exception {
    assertEquals(List.of("categoryAccounts[1].productCategoryId:DUPLICATE_CATEGORY"), errors(send("POST", SETUP, """
        {"categoryAccounts": [{"productCategoryId": %d, "revenueAccountId": %d},
                              {"productCategoryId": %d, "revenueAccountId": %d}]}"""
        .formatted(labour, services, labour, revenue), admin)));
  }

  @Test
  void unexpectedAccountsAreWarnedAboutNotRefused() throws Exception {
    String body = """
        {"receivablesAccountId": %d, "revenueAccountId": %d,
         "categoryAccounts": [{"productCategoryId": %d, "revenueAccountId": %d}]}"""
        .formatted(manualReceivables, expense, hardware, receivables);

    JsonNode calculated = ok(200, send("POST", SETUP + "/calculate", body, admin));

    assertEquals(List.of("categoryAccounts[0].revenueAccountId:WRONG_ACCOUNT_TYPE",
        "receivablesAccountId:NOT_A_CONTROL_ACCOUNT", "revenueAccountId:WRONG_ACCOUNT_TYPE"),
        codes(calculated.get("warnings")));
    assertEquals("[]", calculated.get("errors").toString());
    JsonNode expected = calculated.get("warnings").get(2);
    assertEquals("REVENUE", expected.get("params").get("expected").asText());
    ok(201, send("POST", SETUP, body, admin)); // saved all the same
  }

  @Test
  void readersReadTheSetupAndChangeNothing() throws Exception {
    long id = ok(201, send("POST", SETUP, complete(), admin)).get("id").asLong();

    assertEquals(receivables, ok(200, send("GET", SETUP + "/" + id, null, reader)).get("receivablesAccountId")
        .asLong());
    assertEquals(403, send("POST", SETUP, "{}", reader).statusCode());
    assertEquals(403, send("PATCH", SETUP + "/" + id, "{\"version\": 0, \"gstAccountId\": null}", reader)
        .statusCode());
  }

  @Test
  void metaDescribesTheSetupPage() throws Exception {
    JsonNode setup = null;
    for (JsonNode r : ok(200, send("GET", "/meta", null, admin)).get("resources")) {
      if (r.get("key").asText().equals("salesSetup")) {
        setup = r;
      }
    }

    JsonNode layout = setup.get("layout");
    assertEquals("Comptes", layout.get("sections").get(0).get("label").asText());
    assertEquals("[\"gstAccountId\",\"hstAccountId\",\"qstAccountId\",\"pstAccountId\"]",
        layout.get("sections").get(1).get("fields").toString());
    assertEquals("categoryAccounts", layout.get("collections").get(0).get("name").asText());
  }
}
