package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesModule;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationController;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffModule;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;

/**
 * Quotes at the till (docs/ARCHITECTURE.md §33.8, §33.15 step 9c) against
 * MySQL: a cart switched to a quote, saved with its number, printed, found
 * from another store, resumed there at its prices while the price went up,
 * edited and saved again, then switched back to a sale, paid and completed;
 * the refusals (no customer, a payment on account, paying or suspending a
 * quote, saving a cart that isn't one, a gift receipt); voiding a saved
 * quote. 4 planks at 10.00 are 45.99 taxed in Quebec.
 */
class PosQuotesMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the mill's store account; U3 the town store's. */
  private static final long U1 = 2, U2 = 3, U3 = 4;
  private static final long MILL_SITE = 10, TOWN_SITE = 20, MILL_YARD = 1, TOWN_FLOOR = 2;
  private static final String CARTS = PosCartController.CARTS_PATH;
  private static final String DRAWER = PosDrawerController.DRAWER_PATH;

  private static MySqlTestStack stack;
  private static String admin;
  private static long mill, town, walkIn, supervisor, cashierRole, cad, plank;
  private static long till;
  private static long cash;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosQuotesMySqlTest.class, AuthSettings.defaults(), PosQuotesMySqlTest::seed);
    for (String u : List.of("U1", "MILL", "TOWN")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = stack.idOf("gl_accounts", "account_no", ACME, "1015");
    cash = stack.idOf("tender_types", ACME, "CASH");
    ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"MISTAKE\", \"name\": \"Mistake\", \"kind\": \"VOID\"}",
        admin));
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cashierRole = stack.idOf("pos_roles", ACME, "CASHIER");
    cad = stack.idOf("currencies", ACME, "CAD");
    walkIn = customer("Walk-in");
    mill = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(MILL_SITE, walkIn), admin)));
    town = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "TOWN", "name": "Town store", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(TOWN_SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}"
        .formatted(U2, MILL_SITE), admin));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}"
        .formatted(U3, TOWN_SITE), admin));
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    plank = id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-1", "name": "2x6x12", "type": "INVENTORY", "unitAmount": "10.00", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}""".formatted(cad, unit, category),
        admin)));
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "1000", "unitCost": "4.00"},
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "1000", "unitCost": "4.00"}]}"""
        .formatted(LocalDate.now(), plank, MILL_YARD, plank, TOWN_FLOOR), admin)));
    ok(200, send("POST", "/inventory/journals/" + journal + "/post", null, admin));
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.companyWith(ACME, "ACME", List.of("ca-tax", "ca-accounts", "pos"));
    seed.user(U1, "U1", "Admin", ACME).user(U2, "MILL", "Mill", ACME).user(U3, "TOWN", "Town", ACME);
    seed.member(U1, ACME).member(U2, ACME).member(U3, ACME);
    seed.role(ACME, 11, "STORE", List.of("devices.storeAccount.read"));
    seed.administrator(U1, ACME).assign(U2, ACME, 11).assign(U3, ACME, 11);
    seed.st().execute("""
        INSERT INTO sites (id, company_id, code, name, kind, default_location_id, created_by, updated_by, version,
                           province_code, country_code, is_enabled, created_at, updated_at) VALUES
          (10, 2, 'MILL', 'Sawmill counter', 'STORE', 1, 2, 2, 0, 'QC', 'CA', TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP()),
          (20, 2, 'TOWN', 'Town store', 'STORE', 2, 2, 2, 0, 'QC', 'CA', TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (2, 2, 20, 'TOWN-FLOOR', 'Floor', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP())""");
  }

  // ---- tests ----

  @Test
  void aQuoteIsSavedPrintedFoundElsewhereAndSoldAtItsPrices() throws Exception {
    long customer = customer("Deck builder");
    Till t = openTill(cashierRole, MILL_SITE, mill, "MILL");
    long id = cart(t, customer, "4");
    long version = cartOf(t, id).get("version").asLong();
    JsonNode quote = ok(200, pos("PATCH", CARTS + "/" + id, t, "{\"version\": %d, \"isQuote\": true}"
        .formatted(version))).get("cart");
    assertTrue(quote.get("isQuote").asBoolean(), quote.toString());
    assertCode(409, "CART_IS_QUOTE", pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "45.99")));
    assertCode(409, "CART_IS_QUOTE", pos("POST", CARTS + "/" + id + "/complete", t, "{}"));
    assertCode(409, "CART_IS_QUOTE", pos("POST", CARTS + "/" + id + "/suspend", t, "{}"));

    // saved: numbered for its store, off the register, its lines quoted on the session's date
    JsonNode saved = ok(200, pos("POST", CARTS + "/" + id + "/quote", t, "{\"note\": \"Deck, phase 1\"}"))
        .get("cart");
    assertEquals("QUOTE", saved.get("status").asText());
    String quoteNo = saved.get("quoteNo").asText();
    assertTrue(quoteNo.matches("Q%04d\\d{6}".formatted(mill)), quoteNo);
    assertEquals(LocalDate.now().toString(), saved.get("quotedOn").asText());
    assertEquals(t.employeeId(), saved.get("quotedByEmployeeId").asLong());
    assertEquals("Deck, phase 1", saved.get("note").asText());
    assertEquals(LocalDate.now().toString(), saved.get("lines").get(0).get("quotedOn").asText());
    assertEquals("45.99", money(saved.get("total")));
    assertCode(404, "NO_OPEN_CART", pos("GET", CARTS + "/current", t, null));

    // printed, as often as asked: never a copy
    for (int i = 0; i < 2; i++) {
      JsonNode printed = ok(200, pos("POST", CARTS + "/" + id + "/receipts", t, "{\"language\": \"en\"}"));
      assertEquals("QUOTE", printed.get("print").get("kind").asText());
      assertFalse(printed.get("print").get("copy").asBoolean(), printed.toString());
      String plain = printed.get("layout").get("plain").asText();
      for (String expected : List.of("Q U O T E", "Quote: " + quoteNo, "Deck builder", "T O T A L",
          "Prices of " + LocalDate.now() + ", held.")) {
        assertTrue(plain.contains(expected), expected + " in\n" + plain);
      }
      assertFalse(plain.contains("Change") || plain.contains("COPY"), plain);
    }
    assertCode(409, "NOT_COMPLETED", pos("POST", CARTS + "/" + id + "/receipts", t, "{\"gift\": true}"));

    // the price goes up; the quote is found and resumed at another store, at its prices
    price("12.00");
    Till other = openTill(cashierRole, TOWN_SITE, town, "TOWN");
    JsonNode found = ok(200, pos("GET", CARTS + "/quotes?customerId=" + customer, other, null));
    assertEquals(1, found.get("data").size(), found.toString());
    assertEquals(quoteNo, found.get("data").get(0).get("quoteNo").asText());
    assertEquals("MILL", found.get("data").get(0).get("store").get("code").asText());
    assertEquals(id, ok(200, pos("GET", CARTS + "/quotes?quoteNo=" + quoteNo, other, null)).get("data").get(0)
        .get("id").asLong());
    ok(200, pos("GET", CARTS + "/" + id, other, null));
    JsonNode resumed = ok(200, pos("POST", CARTS + "/" + id + "/resume", other, null)).get("cart");
    assertEquals("OPEN", resumed.get("status").asText());
    assertEquals(town, resumed.get("storeId").asLong());
    assertEquals(TOWN_FLOOR, resumed.get("locationId").asLong());
    assertEquals("CA-QC", resumed.get("placeOfSupply").asText());
    assertEquals("10.00", money(resumed.get("lines").get(0).get("unitPrice")));
    assertEquals("45.99", money(resumed.get("total")));

    // a scan adds a line at today's price; saved again, the same number, the new line quoted too
    JsonNode scanned = ok(200, pos("POST", CARTS + "/" + id + "/scans", other,
        "{\"scans\": [{\"code\": \"P-1\", \"quantity\": 1}]}")).get("cart");
    assertEquals(2, scanned.get("lines").size(), scanned.toString());
    assertEquals("12.00", money(scanned.get("lines").get(1).get("unitPrice")));
    assertTrue(scanned.get("lines").get(1).get("quotedOn").isNull(), scanned.toString());
    JsonNode again = ok(200, pos("POST", CARTS + "/" + id + "/quote", other, "{}")).get("cart");
    assertEquals(quoteNo, again.get("quoteNo").asText());
    assertEquals(LocalDate.now().toString(), again.get("lines").get(1).get("quotedOn").asText());

    // switched back to a sale: paid and completed at the quoted prices
    ok(200, pos("POST", CARTS + "/" + id + "/resume", other, null));
    long v = cartOf(other, id).get("version").asLong();
    JsonNode sale = ok(200, pos("PATCH", CARTS + "/" + id, other, "{\"version\": %d, \"isQuote\": false}"
        .formatted(v))).get("cart");
    assertEquals("59.79", money(sale.get("total"))); // 52.00 taxed
    ok(200, pos("POST", CARTS + "/" + id + "/payments", other, pay(cash, "59.80")));
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", other, "{}")).get("cart");
    assertEquals("COMPLETED", done.get("status").asText());
    assertEquals(quoteNo, done.get("quoteNo").asText());
    JsonNode invoice = ok(200, send("GET", "/sales/posted-invoices/" + done.get("invoiceId").asLong(), null, admin));
    assertEquals("10.00", money(invoice.get("lines").get(0).get("unitPrice")));
    assertEquals(customer, invoice.get("customerId").asLong());
    String receipt = ok(200, pos("POST", CARTS + "/" + id + "/receipts", other, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    assertTrue(receipt.contains("From quote " + quoteNo), receipt);
    assertEquals(0, ok(200, pos("GET", CARTS + "/quotes?quoteNo=" + quoteNo, other, null)).get("data").size());

    // its history says it was quoted, then resumed
    String history = ok(200, send("GET", PosModule.TRANSACTIONS_PATH + "/" + id + "/history", null, admin))
        .toString();
    assertTrue(history.contains("QUOTED") && history.contains("RESUMED"), history);
  }

  @Test
  void aQuoteIsACustomersAndHoldsSalesOnly() throws Exception {
    long customer = customer("Fence builder");
    Till t = openTill(cashierRole, MILL_SITE, mill, "MILL");
    long id = cart(t, null, "2");
    long version = cartOf(t, id).get("version").asLong();
    assertEquals(List.of("customerId:QUOTE_CUSTOMER_REQUIRED"), errors(pos("PATCH", CARTS + "/" + id, t,
        "{\"version\": %d, \"isQuote\": true}".formatted(version))));
    assertEquals(List.of("customerId:QUOTE_CUSTOMER_REQUIRED"), errors(pos("PATCH", CARTS + "/" + id, t,
        "{\"version\": %d, \"isQuote\": true, \"customerId\": %d}".formatted(version, walkIn))));
    assertCode(409, "NOT_A_QUOTE", pos("POST", CARTS + "/" + id + "/quote", t, "{}"));

    Till next = openTill(cashierRole, MILL_SITE, mill, "MILL");
    assertEquals(List.of("accountPayment:NOT_IN_A_QUOTE"), errors(pos("POST", CARTS, next, """
        {"customerId": %d, "accountPayment": "10.00", "isQuote": true}""".formatted(customer))));
    // a quote from the start, saved empty: refused
    long empty = id(ok(201, pos("POST", CARTS, next, "{\"customerId\": %d, \"isQuote\": true}"
        .formatted(customer))).get("cart"));
    assertCode(409, "EMPTY_CART", pos("POST", CARTS + "/" + empty + "/quote", next, "{}"));
  }

  @Test
  void aSavedQuoteIsVoidedFromAnyStore() throws Exception {
    long customer = customer("Shed builder");
    Till t = openTill(cashierRole, MILL_SITE, mill, "MILL");
    long id = id(ok(201, pos("POST", CARTS, t, "{\"customerId\": %d, \"isQuote\": true}".formatted(customer)))
        .get("cart"));
    ok(200, pos("POST", CARTS + "/" + id + "/scans", t, "{\"scans\": [{\"code\": \"P-1\", \"quantity\": 3}]}"));
    String quoteNo = ok(200, pos("POST", CARTS + "/" + id + "/quote", t, "{}")).get("cart").get("quoteNo").asText();

    Till boss = openTill(supervisor, TOWN_SITE, town, "TOWN");
    JsonNode voided = ok(200, pos("POST", CARTS + "/" + id + "/void", boss,
        "{\"reasonCode\": \"MISTAKE\", \"note\": \"Customer went elsewhere\"}")).get("cart");
    assertEquals("VOIDED", voided.get("status").asText());
    assertEquals(quoteNo, voided.get("quoteNo").asText());
    assertEquals(0, ok(200, pos("GET", CARTS + "/quotes?customerId=" + customer, boss, null)).get("data").size());
    assertCode(409, "CART_NOT_SUSPENDED", pos("POST", CARTS + "/" + id + "/resume", t, null));
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String token, long employeeId,
      String employeeNo, long site, String storeUser) {
  }

  private static JsonNode cartOf(Till t, long id) throws Exception {
    return ok(200, pos("GET", CARTS + "/" + id, t, null)).get("cart");
  }

  private static long customer(String name) throws Exception {
    return id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "%s", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"}"""
        .formatted(name, cad), admin)));
  }

  /** A cart of planks, to the customer (null: the walk-in). */
  private static long cart(Till t, Long customerId, String quantity) throws Exception {
    long id = id(ok(201, pos("POST", CARTS, t, customerId == null ? "{}"
        : "{\"customerId\": " + customerId + "}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + id + "/scans", t, """
        {"scans": [{"code": "P-1", "quantity": "%s"}]}""".formatted(quantity)));
    return id;
  }

  /** The plank's regular price from now on. */
  private static void price(String unitPrice) throws SQLException {
    sql("UPDATE product_prices SET unit_price = ? WHERE product_id = ?", new BigDecimal(unitPrice), plank);
  }

  private static String pay(long tender, String amount) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\"}".formatted(tender, amount);
  }

  /** A paired workstation of the store with a register, its drawer opened by an employee of this POS role. */
  private static Till openTill(long posRole, long site, long storeId, String storeUser) throws Exception {
    String code = "C" + (++codes);
    JsonNode w = ok(201, send("POST", WorkstationController.PATH, "{\"code\": \"%s\", \"siteId\": %d}"
        .formatted(code, site), admin));
    long workstation = id(w);
    String key = ok(200, send("POST", WorkstationController.PATH + "/" + workstation + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "mac", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID(), code), admin)).get("deviceKey").asText();
    long register = id(ok(201, send("POST", PosModule.REGISTERS_PATH, """
        {"code": "%s", "name": "Till", "storeId": %d, "workstationId": %d, "cashAccountId": %d}"""
        .formatted(code, storeId, workstation, till), admin)));
    Till t = signIn(new Till(workstation, key, register, null, 0, null, site, storeUser), supervisor);
    ok(200, pos("POST", DRAWER + "/open", t, null));
    return posRole == supervisor ? t : signIn(t, posRole);
  }

  /** Another employee of this POS role signed in on the same workstation. */
  private static Till signIn(Till t, long posRole) throws Exception {
    String employeeNo = "E" + (++codes);
    long employee = id(ok(201, send("POST", StaffModule.EMPLOYEES_PATH, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %d}"""
        .formatted(employeeNo, employeeNo, t.site(), posRole), admin)));
    ok(200, send("POST", StaffModule.EMPLOYEES_PATH + "/" + employee + "/pin", "{\"pin\": \"" + PIN + "\"}", admin));
    String storeAccount = stack.login(t.storeUser(), PASSWORD);
    String token = ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "%s", "pin": "%s"}""".formatted(employeeNo, PIN), storeAccount, ACME,
        Map.of(DeviceKeys.HEADER, t.key()))).get("token").asText();
    return new Till(t.workstationId(), t.key(), t.registerId(), token, employee, employeeNo, t.site(),
        t.storeUser());
  }

  private static String money(JsonNode n) {
    return new BigDecimal(n.asText()).setScale(2).toPlainString();
  }

  private static HttpResponse<String> pos(String method, String path, Till t, String body) throws Exception {
    return stack.send(method, path, body, t.token(), ACME, Map.of(DeviceKeys.HEADER, t.key()));
  }

  private static void sql(String sql, Object... params) throws SQLException {
    try (var c = stack.dataSource().getConnection(); var ps = c.prepareStatement(sql)) {
      for (int i = 0; i < params.length; i++) {
        ps.setObject(i + 1, params[i]);
      }
      assertTrue(ps.executeUpdate() > 0, sql);
      if (!c.getAutoCommit()) {
        c.commit();
      }
    }
  }

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token, ACME);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static void assertCode(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), code + ": " + r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
  }

  /** A 422's errors as "field:CODE", sorted. */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":"
        + e.get("code").asText()));
    return out.stream().sorted().toList();
  }
}
