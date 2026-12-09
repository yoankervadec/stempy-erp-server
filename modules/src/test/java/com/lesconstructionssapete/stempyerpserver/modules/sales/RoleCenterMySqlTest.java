package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;

/**
 * The Role Center and counts (docs/ARCHITECTURE.md §23.15 D15) against the
 * real schema: QUERY {path}/count, GET /home's cues for each role, and each
 * cue's link run as the list it opens.
 */
class RoleCenterMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();

  private static MySqlTestStack stack;
  private static String admin; // U1: ADMINISTRATOR
  private static String clerk; // U2: invoices only, no ledger
  private static String reader; // U3: products only
  private static String today;
  private static long quebec, bolts;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(RoleCenterMySqlTest.class, AuthSettings.defaults(), RoleCenterMySqlTest::seed);
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    clerk = stack.login("U2", PASSWORD);
    reader = stack.login("U3", PASSWORD);
    // the company's day (America/Toronto): cues count from it
    LocalDate day = LocalDate.now(ZoneId.of("America/Toronto"));
    today = day.toString();

    // the books for this year: receivables, revenue, GST and QST payable
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\":\"" + day.withDayOfYear(1) + "\"}", admin));
    long receivables = account("1200", "ASSET", ",\"manualPosting\":false");
    long revenue = account("4000", "REVENUE", "");
    long gst = account("2310", "LIABILITY", ",\"manualPosting\":false");
    long qst = account("2320", "LIABILITY", ",\"manualPosting\":false");
    ok(201, send("POST", SalesModule.SETUP_PATH, """
        {"receivablesAccountId": %d, "revenueAccountId": %d, "gstAccountId": %d, "qstAccountId": %d}"""
        .formatted(receivables, revenue, gst, qst), admin));
    long hardware = ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"HW\",\"description\":\"Hardware\"}", admin)).get("id").asLong();
    quebec = ok(201, send("POST", "/masterdata/customers", """
        {"name": "Quebec client", "currencyId": 1, "countryCode": "CA", "provinceCode": "QC",
         "postalCode": "H2X 1Y4"}""", admin)).get("id").asLong();
    bolts = ok(201, send("POST", "/masterdata/products", """
        {"productNo": "BOLT", "name": "Bolts", "unitAmount": "100.0000", "currencyId": 1, "unitOfMeasureId": 1,
         "productCategoryId": %d}""".formatted(hardware), admin)).get("id").asLong();
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(Statement st) throws SQLException {
    st.execute("INSERT INTO companies (id, code, is_enabled, base_currency_code, version, default_language, time_zone, created_at, updated_at, country_code) VALUES (1, 'ACME', TRUE, 'CAD', 0, 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA')");
    st.execute("INSERT INTO currencies (id, code, name, is_enabled, version, created_at, updated_at) VALUES (1, 'CAD', 'Canadian dollar', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("INSERT INTO units_of_measure (id, code, description, version, created_at, updated_at, is_enabled) VALUES (1, 'UN', 'Unit', 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE)");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'U1', 'Admin', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 1, 'U2', 'Clerk', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (3, 1, 'U3', 'Reader', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES (1, 1, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP()), (3, 1, TRUE, UTC_TIMESTAMP())");
    // each user is sales staff: their new invoices go to them (§33.11)
    st.execute("INSERT INTO sales_staff (company_id, code, name, user_id, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES "
        + "(1, 'S1', 'Staff 1', 1, 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (1, 'S2', 'Staff 2', 2, 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (1, 'S3', 'Staff 3', 3, 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (11, 'SALES_CLERK', 'Clerk', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (12, 'READER', 'Reader', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("""
        INSERT INTO role_permissions (role_id, permission) VALUES
          (11, 'sales.invoice.read'), (11, 'sales.invoice.create'), (11, 'sales.invoice.update'),
          (12, 'masterdata.product.read')""");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at)
        SELECT 1, 1, id, UTC_TIMESTAMP() FROM roles WHERE code = 'ADMINISTRATOR'""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES (2, 1, 11, UTC_TIMESTAMP()), (3, 1, 12, UTC_TIMESTAMP())");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static long account(String no, String type, String more) throws Exception {
    return ok(201, send("POST", "/gl/accounts", "{\"accountNo\":\"%s\",\"name\":\"Account %s\",\"accountType\":\"%s\"%s}"
        .formatted(no, no, type, more), admin)).get("id").asLong();
  }

  private static long draft() throws Exception {
    return ok(201, send("POST", INVOICES, "{\"customerId\": %d, \"invoiceDate\": \"%s\", \"lines\": [{\"productId\": %d, \"quantity\": \"1\"}]}"
        .formatted(quebec, today, bolts), admin)).get("id").asLong();
  }

  /** The cues of each group, by key. */
  private static Map<String, JsonNode> cues(JsonNode home) {
    Map<String, JsonNode> out = new LinkedHashMap<>();
    for (JsonNode g : home.get("groups")) {
      for (JsonNode c : g.get("cues")) {
        out.put(c.get("key").asText(), c);
      }
    }
    return out;
  }

  private static List<String> modules(JsonNode home) {
    List<String> out = new ArrayList<>();
    home.get("groups").forEach(g -> out.add(g.get("module").asText()));
    return out;
  }

  /** A cue's link as the list body the client sends: its values are already filled in. */
  private static String listBody(JsonNode link) throws Exception {
    List<Map<String, Object>> conditions = new ArrayList<>();
    for (JsonNode c : link.get("where").get("and")) {
      assertTrue(c.get("value").has("value"), "filled in: " + c);
      conditions.add(Map.of("field", c.get("field").asText(), "op", c.get("op").asText(),
          "value", JSON.convertValue(c.get("value").get("value"), Object.class)));
    }
    return JSON.writeValueAsString(Map.of("where", Map.of("and", conditions), "page", Map.of("limit", 200)));
  }

  private static String path(String resource) {
    return switch (resource) {
      case "salesInvoice" -> INVOICES;
      case "glJournalEntry" -> "/gl/journal-entries";
      case "glPeriod" -> "/gl/periods";
      default -> throw new AssertionError(resource);
    };
  }

  // ---- tests ----

  @Test
  void eachCueCountsTheRowsItsLinkOpens() throws Exception {
    draft();
    draft();
    long posted = draft();
    ok(200, send("POST", INVOICES + "/" + posted + "/post", null, admin));

    JsonNode home = ok(200, send("GET", "/home", null, admin));
    assertEquals(today, home.get("today").asText());
    assertEquals(List.of("gl", "sales"), modules(home).stream().filter(m -> m.equals("gl") || m.equals("sales"))
        .toList());
    Map<String, JsonNode> cues = cues(home);
    assertEquals("Factures brouillons", cues.get("salesDraftInvoices").get("label").asText());
    Map<String, Long> counts = new LinkedHashMap<>();
    cues.forEach((key, c) -> counts.put(key, c.get("count").asLong()));
    assertEquals(Map.of("glEntriesThisMonth", 1L, "glOpenPeriods", 12L, "salesDraftInvoices", 2L,
        "salesDraftCreditNotes", 0L, "salesInvoicesThisMonth", 1L), counts);

    // the month's start is filled in, so the link opens exactly the rows counted, and /count agrees
    JsonNode thisMonth = cues.get("salesInvoicesThisMonth").get("link");
    assertTrue(thisMonth.toString().contains("\"value\":{\"value\":\"" + today.substring(0, 8) + "01\"}"),
        thisMonth.toString());
    for (JsonNode c : cues.values()) {
      JsonNode link = c.get("link");
      String body = listBody(link);
      String list = path(link.get("list").asText());
      assertEquals(c.get("count").asLong(), ok(200, send("QUERY", list, body, admin)).get("data").size(),
          c.get("key").asText());
      JsonNode count = ok(200, send("QUERY", list + "/count", body, admin));
      assertEquals(c.get("count").asLong(), count.get("count").asLong(), c.get("key").asText());
      assertFalse(count.get("more").asBoolean());
      assertFalse(c.get("more").asBoolean());
    }

    // Navigate's link counted: the posting, then its reversal too
    long entry = ok(200, send("GET", INVOICES + "/" + posted, null, admin)).get("journalEntryId").asLong();
    String navigate = JSON.writeValueAsString(Map.of("where", Map.of("and", List.of(
        Map.of("field", "sourceType", "op", "in", "value", List.of("sales.invoice", "sales.credit-note")),
        Map.of("field", "sourceId", "op", "equals", "value", posted)))));
    assertEquals(1, ok(200, send("QUERY", "/gl/journal-entries/count", navigate, admin)).get("count").asLong());
    ok(201, send("POST", "/gl/journal-entries/" + entry + "/reverse", "{\"postingDate\": \"" + today + "\"}", admin));
    assertEquals(2, ok(200, send("QUERY", "/gl/journal-entries/count", navigate, admin)).get("count").asLong());
  }

  @Test
  void aRoleSeesTheCuesOfWhatItCanRead() throws Exception {
    JsonNode clerks = ok(200, send("GET", "/home", null, clerk));
    assertEquals(List.of("sales"), modules(clerks));
    assertEquals(List.of("salesDraftInvoices", "salesDraftCreditNotes", "salesInvoicesThisMonth"),
        List.copyOf(cues(clerks).keySet()));
    assertEquals("Ventes", clerks.get("groups").get(0).get("label").asText());

    assertEquals("[]", ok(200, send("GET", "/home", null, reader)).get("groups").toString());
  }

  @Test
  void aCountNeedsTheListsPermissionAndRefusesWhatTheListRefuses() throws Exception {
    HttpResponse<String> forbidden = send("QUERY", "/gl/journal-entries/count", null, clerk);
    assertEquals(403, forbidden.statusCode(), forbidden.body());

    HttpResponse<String> bad = send("QUERY", INVOICES + "/count",
        "{\"where\": {\"field\": \"nope\", \"op\": \"equals\", \"value\": 1}}", clerk);
    assertEquals(422, bad.statusCode(), bad.body());

    // an empty body counts them all
    JsonNode all = ok(200, send("QUERY", "/gl/periods/count", null, admin));
    assertEquals(12, all.get("count").asLong());
    assertEquals(401, send("GET", "/home", null, null).statusCode());
  }
}
