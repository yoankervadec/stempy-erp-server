package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;

/**
 * Draft sales invoices (docs/ARCHITECTURE.md §28.4) against MySQL, with the
 * tax data of the test seed: defaults from the customer and the product, Quebec and
 * Ontario taxes, zero-rated and negative lines, an invoice in USD, tax gaps
 * as warnings, the rules that refuse a draft, and a posted invoice locked.
 */
class SalesInvoiceDraftMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final String DATE = "2026-11-15"; // within the seeded rates
  private static final long CAD = 1, USD = 2;

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin; // U1: ADMINISTRATOR of ACME (base currency CAD)
  private static String reader; // U2: sales.invoice.read

  private static long quebec, ontario, american, disabledCustomer;
  private static long bolts, exportService, usdWidget;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SalesInvoiceDraftMySqlTest.class, AuthSettings.defaults(),
        SalesInvoiceDraftMySqlTest::seed);
    for (String u : List.of("U1", "U2")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());

    quebec = customer("Quebec client", CAD, "CA", "QC", "H2X 1Y4", "");
    ontario = customer("Ontario client", CAD, "CA", "ON", "M5V 2T6", "");
    american = customer("US client", USD, "US", null, null, "");
    disabledCustomer = customer("Gone client", CAD, "CA", "QC", "H2X 1Y4", ",\"isEnabled\":false");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"HW\",\"description\":\"Hardware\"}", admin)));
    bolts = product("BOLT", "Bolts", "100.0000", CAD, "STANDARD", category);
    exportService = product("EXP", "Export service", "80.0000", CAD, "ZERO_RATED", category);
    usdWidget = product("WIDGET", "Widget", "12.5000", USD, "STANDARD", category);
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
    st.execute("INSERT INTO currencies (id, code, name, is_enabled, version, created_at, updated_at) VALUES (1, 'CAD', 'Canadian dollar', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()), "
        + "(2, 'USD', 'US dollar', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("INSERT INTO units_of_measure (id, code, description, version, created_at, updated_at, is_enabled) VALUES (1, 'UN', 'Unit', 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE)");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'U1', 'Admin', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 1, 'U2', 'Reader', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES (1, 1, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP())");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (11, 'SALES_READER', 'Reader', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("INSERT INTO role_permissions (role_id, permission) VALUES (11, 'sales.invoice.read')");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at)
        SELECT 1, 1, id, UTC_TIMESTAMP() FROM roles WHERE code = 'ADMINISTRATOR'""");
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

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static long customer(String name, long currency, String country, String province, String postalCode,
      String more) throws Exception {
    String address = province == null ? "" : ",\"provinceCode\":\"%s\",\"postalCode\":\"%s\"".formatted(province,
        postalCode);
    return id(ok(201, send("POST", "/masterdata/customers", "{\"name\":\"%s\",\"currencyId\":%d,\"countryCode\":\"%s\"%s%s}"
        .formatted(name, currency, country, address, more), admin)));
  }

  private static long product(String no, String name, String price, long currency, String taxCategory,
      long category) throws Exception {
    return id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "%s", "name": "%s", "unitAmount": "%s", "currencyId": %d, "unitOfMeasureId": 1,
         "productCategoryId": %d, "taxCategoryCode": "%s"}""".formatted(no, name, price, currency, category,
        taxCategory), admin)));
  }

  private static JsonNode create(String body) throws Exception {
    return ok(201, send("POST", INVOICES, body, admin));
  }

  private static List<String> problems(JsonNode list) {
    List<String> out = new ArrayList<>();
    list.forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out.stream().sorted().toList();
  }

  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    return problems(MySqlTestStack.json(r).get("errors"));
  }

  private static void assertAmount(String expected, JsonNode value) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(value.asText())),
        "expected " + expected + ", was " + value);
  }

  // ---- defaults and taxes ----

  @Test
  void aQuebecDraftTakesItsDefaultsAndBothTaxes() throws Exception {
    JsonNode inv = create("""
        {"customerId": %d, "invoiceDate": "%s",
         "lines": [{"productId": %d, "quantity": "2"},
                   {"description": "Labour", "quantity": "3", "unitPrice": "50"}]}"""
        .formatted(quebec, DATE, bolts));

    assertEquals("DRAFT", inv.get("status").asText());
    assertTrue(inv.get("invoiceNo").isNull());
    assertEquals(CAD, inv.get("currencyId").asLong());
    assertEquals("CA-QC", inv.get("placeOfSupply").asText());
    assertEquals("2026-12-15", inv.get("dueDate").asText());
    JsonNode bolt = inv.get("lines").get(0);
    assertEquals(1, bolt.get("lineNo").asInt());
    assertEquals("Bolts", bolt.get("description").asText());
    assertEquals(1, bolt.get("unitOfMeasureId").asLong());
    assertAmount("100", bolt.get("unitPrice"));
    assertEquals("STANDARD", bolt.get("taxCategoryCode").asText());
    assertAmount("200.00", bolt.get("lineAmount"));
    assertEquals("STANDARD", inv.get("lines").get(1).get("taxCategoryCode").asText()); // free text: STANDARD
    // 350.00: GST 5 % = 17.50, QST 9.975 % = 34.9125 -> 34.91, once on the document
    assertAmount("350.00", inv.get("subtotal"));
    assertAmount("17.50", inv.get("gstAmount"));
    assertAmount("34.91", inv.get("qstAmount"));
    assertAmount("0", inv.get("hstAmount"));
    assertAmount("52.41", inv.get("taxTotal"));
    assertAmount("402.41", inv.get("total"));
    // the line taxes add up to the document's (200: 10.00 + 19.95; 150: 7.50 + 14.96)
    assertAmount("29.95", bolt.get("taxAmount"));
    assertAmount("22.46", inv.get("lines").get(1).get("taxAmount"));
    assertEquals(inv, ok(200, send("GET", INVOICES + "/" + id(inv), null, admin)));
  }

  @Test
  void aNewInvoicesCalculationKeepsTheDeclaredDefaultsGetNewShows() throws Exception {
    JsonNode doc = ok(200, send("POST", INVOICES + "/calculate", """
        {"customerId": %d, "invoiceDate": "%s", "lines": [{"productId": %d, "quantity": "1"}]}"""
        .formatted(quebec, DATE, bolts), admin)).get("document");

    assertEquals("DRAFT", doc.get("status").asText());
    assertEquals("INVOICE", doc.get("kind").asText());
  }

  @Test
  void anOntarioDraftHasHstAndAZeroRatedLineNone() throws Exception {
    JsonNode inv = create("""
        {"customerId": %d, "invoiceDate": "%s",
         "lines": [{"productId": %d, "quantity": "1"}, {"productId": %d, "quantity": "1"}]}"""
        .formatted(ontario, DATE, bolts, exportService));

    assertEquals("CA-ON", inv.get("placeOfSupply").asText());
    assertAmount("13.00", inv.get("hstAmount"));
    assertAmount("0", inv.get("gstAmount"));
    assertAmount("0", inv.get("lines").get(1).get("taxAmount"));
    assertEquals("ZERO_RATED", inv.get("lines").get(1).get("taxCategoryCode").asText());
    assertAmount("193.00", inv.get("total"));
  }

  @Test
  void aDiscountLineIsANegativeLine() throws Exception {
    JsonNode inv = create("""
        {"customerId": %d, "invoiceDate": "%s",
         "lines": [{"productId": %d, "quantity": "1"},
                   {"description": "Discount", "quantity": "1", "unitPrice": "-20"}]}"""
        .formatted(ontario, DATE, bolts));

    assertAmount("80.00", inv.get("subtotal"));
    assertAmount("10.40", inv.get("hstAmount"));
    assertAmount("-2.60", inv.get("lines").get(1).get("taxAmount"));
  }

  @Test
  void aUsdCustomerIsInvoicedInUsdAtItsOwnPrices() throws Exception {
    String body = """
        {"customerId": %d, "invoiceDate": "%s", "placeOfSupply": "CA-QC",
         "lines": [{"productId": %d, "quantity": "2"}, {"productId": %d, "quantity": "1"%s}]}""";

    JsonNode calculated = ok(200, send("POST", INVOICES + "/calculate",
        body.formatted(american, DATE, usdWidget, bolts, ""), admin));
    JsonNode inv = create(body.formatted(american, DATE, usdWidget, bolts, ", \"unitPrice\": \"70\""));

    // the CAD-priced bolts need a price: a warning, then the save's REQUIRED
    assertEquals(List.of("lines[1].unitPrice:PRICE_IN_OTHER_CURRENCY"), problems(calculated.get("warnings")));
    assertEquals(List.of("lines[1].unitPrice:REQUIRED"), problems(calculated.get("errors")));
    assertEquals(USD, inv.get("currencyId").asLong());
    assertAmount("12.5", inv.get("lines").get(0).get("unitPrice"));
    assertAmount("95.00", inv.get("subtotal"));
    assertAmount("4.75", inv.get("gstAmount"));
    assertAmount("9.48", inv.get("qstAmount")); // 95 x 9.975 % = 9.47625
  }

  // ---- tax gaps are warnings on a draft ----

  @Test
  void taxesThatCantBeComputedYetAreWarningsNotErrors() throws Exception {
    String noPlace = """
        {"customerId": %d, "invoiceDate": "%s", "lines": [{"description": "Work", "quantity": "1", "unitPrice": "10"}]}"""
        .formatted(american, DATE);
    String oldDate = """
        {"customerId": %d, "invoiceDate": "1990-01-02", "lines": [{"description": "Work", "quantity": "1", "unitPrice": "10"}]}"""
        .formatted(quebec);

    JsonNode withoutPlace = ok(200, send("POST", INVOICES + "/calculate", noPlace, admin));
    JsonNode beforeRates = ok(200, send("POST", INVOICES + "/calculate", oldDate, admin));

    assertEquals(List.of("placeOfSupply:PLACE_OF_SUPPLY_REQUIRED"), problems(withoutPlace.get("warnings")));
    assertEquals(List.of("placeOfSupply:TAX_RULE_NOT_FOUND"), problems(beforeRates.get("warnings")));
    assertEquals("[]", beforeRates.get("errors").toString());
    JsonNode saved = create(oldDate);
    assertAmount("0", saved.get("taxTotal"));
    assertAmount("10.00", saved.get("total"));
  }

  // ---- what refuses a draft ----

  @Test
  void theInvoicesRulesRefuseWhatCantBeInvoiced() throws Exception {
    assertEquals(List.of("lines:NO_LINES"), errors(send("POST", INVOICES,
        "{\"customerId\": %d, \"invoiceDate\": \"%s\", \"lines\": []}".formatted(quebec, DATE), admin)));
    assertEquals(List.of("customerId:CUSTOMER_DISABLED", "dueDate:DUE_BEFORE_INVOICE",
        "lines[0].taxCategoryCode:UNKNOWN_TAX_CATEGORY", "placeOfSupply:INVALID_FORMAT"),
        errors(send("POST", INVOICES, """
            {"customerId": %d, "invoiceDate": "%s", "dueDate": "2026-11-01", "placeOfSupply": "QC",
             "lines": [{"description": "Work", "quantity": "1", "unitPrice": "10", "taxCategoryCode": "LUXURY"}]}"""
            .formatted(disabledCustomer, DATE), admin)));
    // no customer: no currency to start from either
    assertEquals(List.of("currencyId:REQUIRED", "customerId:REQUIRED", "lines[0].description:REQUIRED",
        "lines[0].quantity:REQUIRED", "lines[0].unitPrice:REQUIRED"), errors(send("POST", INVOICES,
            "{\"invoiceDate\": \"%s\", \"lines\": [{}]}".formatted(DATE), admin)));
    assertEquals(List.of("lines[0].lineAmount:READ_ONLY", "status:READ_ONLY", "total:READ_ONLY"),
        errors(send("POST", INVOICES, """
            {"customerId": %d, "invoiceDate": "%s", "status": "POSTED", "total": "1",
             "lines": [{"description": "Work", "quantity": "1", "unitPrice": "10", "lineAmount": "1"}]}"""
            .formatted(quebec, DATE), admin)));
  }

  // ---- changing, deleting, locking ----

  @Test
  void aDraftIsRecalculatedOnEverySaveAndMayBeDeleted() throws Exception {
    JsonNode inv = create("""
        {"customerId": %d, "invoiceDate": "%s", "lines": [{"productId": %d, "quantity": "1"}]}"""
        .formatted(ontario, DATE, bolts));
    long id = id(inv);
    long line = id(inv.get("lines").get(0));

    JsonNode changed = ok(200, send("PATCH", INVOICES + "/" + id, """
        {"version": 0, "lines": [{"id": %d, "quantity": "3"}, {"productId": %d, "quantity": "1"}]}"""
        .formatted(line, exportService), admin));

    assertAmount("380.00", changed.get("subtotal"));
    assertAmount("39.00", changed.get("hstAmount"));
    assertEquals(2, changed.get("lines").get(1).get("lineNo").asInt());
    assertEquals(204, send("DELETE", INVOICES + "/" + id + "?version=1", null, admin).statusCode());
    assertEquals(404, send("GET", INVOICES + "/" + id, null, admin).statusCode());
  }

  @Test
  void aPostedInvoiceIsLocked() throws Exception {
    long id = id(create("""
        {"customerId": %d, "invoiceDate": "%s", "lines": [{"productId": %d, "quantity": "1"}]}"""
        .formatted(quebec, DATE, bolts)));
    // posting arrives with step 5; its effect on the row is enough here
    uow.run(u -> Jdbc.update(u, "UPDATE sales_invoices SET status = 'POSTED', invoice_no = 'INV-T1' WHERE id = ?",
        id));

    HttpResponse<String> change = send("PATCH", INVOICES + "/" + id, "{\"version\": 0, \"notes\": \"x\"}", admin);
    JsonNode meta = ok(200, send("GET", INVOICES + "/" + id, null, admin)).get("_meta");

    assertEquals(409, change.statusCode(), change.body());
    assertEquals("RECORD_LOCKED", MySqlTestStack.json(change).get("code").asText());
    assertEquals("[\"*\"]", meta.get("locked").toString());
    assertEquals(409, send("DELETE", INVOICES + "/" + id + "?version=0", null, admin).statusCode());
  }

  @Test
  void aCustomerWithInvoicesCantBeDeletedOnlyDisabled() throws Exception {
    long used = customer("Busy client", CAD, "CA", "QC", "H2X 1Y4", "");
    long unused = customer("Idle client", CAD, "CA", "QC", "H2X 1Y4", "");
    long invoice = id(create("""
        {"customerId": %d, "invoiceDate": "%s", "lines": [{"productId": %d, "quantity": "1"}]}"""
        .formatted(used, DATE, bolts)));

    HttpResponse<String> refused = send("DELETE", "/masterdata/customers/" + used + "?version=0", null, admin);
    JsonNode meta = ok(200, send("GET", "/masterdata/customers/" + used, null, admin)).get("_meta");

    assertEquals(409, refused.statusCode(), refused.body());
    assertEquals("RECORD_LOCKED", MySqlTestStack.json(refused).get("code").asText());
    assertTrue(!meta.get("can").get("delete").asBoolean());
    assertEquals(204, send("DELETE", "/masterdata/customers/" + unused + "?version=0", null, admin).statusCode());
    // a deleted draft no longer holds its customer
    assertEquals(204, send("DELETE", INVOICES + "/" + invoice + "?version=0", null, admin).statusCode());
    assertEquals(204, send("DELETE", "/masterdata/customers/" + used + "?version=0", null, admin).statusCode());
  }

  // ---- screens and permissions ----

  @Test
  void aNewInvoiceIsDatedTheWorkDateElseTheCompanysToday() throws Exception {
    // the company's day (America/Toronto by default), not UTC's
    assertEquals(java.time.LocalDate.now(java.time.ZoneId.of("America/Toronto")).toString(),
        ok(200, send("GET", INVOICES + "/new", null, admin)).get("invoiceDate").asText());
    ok(200, send("PATCH", "/auth/me", "{\"workDate\": \"2026-10-15\"}", admin));
    try {
      assertEquals("2026-10-15", ok(200, send("GET", INVOICES + "/new", null, admin)).get("invoiceDate").asText());
    } finally {
      ok(200, send("PATCH", "/auth/me", "{\"workDate\": null}", admin));
    }
  }

  @Test
  void aNewInvoiceIsDatedTodayAndMetaDescribesItsPage() throws Exception {
    JsonNode blank = ok(200, send("GET", INVOICES + "/new", null, admin));
    JsonNode invoices = null;
    for (JsonNode r : ok(200, send("GET", "/meta", null, admin)).get("resources")) {
      if (r.get("key").asText().equals("salesInvoice")) {
        invoices = r;
      }
    }

    assertEquals("DRAFT", blank.get("status").asText());
    assertTrue(blank.get("invoiceDate").asText().matches("\\d{4}-\\d{2}-\\d{2}"));
    JsonNode layout = invoices.get("layout");
    assertEquals("[\"lineDiscountTotal\",\"orderDiscountTotal\",\"subtotal\",\"gstAmount\",\"hstAmount\",\"qstAmount\",\"pstAmount\",\"taxTotal\",\"total\"]",
        layout.get("summary").toString());
    JsonNode lineAmount = null;
    for (JsonNode c : layout.get("collections").get(0).get("columns")) {
      if (c.get("name").asText().equals("lineAmount")) {
        lineAmount = c;
      }
    }
    assertEquals("invoice.currencyId", lineAmount.get("currencyField").asText());
    assertTrue(lineAmount.get("rounded").asBoolean());
  }

  @Test
  void readersReadInvoicesAndChangeNothing() throws Exception {
    long id = id(create("""
        {"customerId": %d, "invoiceDate": "%s", "lines": [{"productId": %d, "quantity": "1"}]}"""
        .formatted(quebec, DATE, bolts)));

    assertEquals(1, ok(200, send("GET", INVOICES + "/" + id, null, reader)).get("lines").size());
    assertEquals(403, send("POST", INVOICES + "/calculate", "{}", reader).statusCode());
    assertEquals(403, send("PATCH", INVOICES + "/" + id, "{\"version\": 0, \"notes\": \"x\"}", reader).statusCode());
  }
}
