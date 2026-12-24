package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.LongStream;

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
 * What a till reads to work (docs/ARCHITECTURE.md §33.15 step 9g) against
 * MySQL: /pos/till-setup and its ETag, the customer search, and the cart's
 * customer named, the stock here and elsewhere (step 9i), all with a store
 * account that holds no permission at all.
 */
class PosTillSetupMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the store's account, without any role. */
  private static final long U1 = 2, U2 = 3;
  private static final long SITE = 10, SITE2 = 11, WAREHOUSE = 12;
  private static final String SETUP = PosTillSetupController.SETUP_PATH;

  private static MySqlTestStack stack;
  private static String admin;
  private static long store, till, supervisor, cad, walkIn;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosTillSetupMySqlTest.class, AuthSettings.defaults(), PosTillSetupMySqlTest::seed);
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    till = stack.idOf("gl_accounts", "account_no", ACME, "1015");
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cad = stack.idOf("currencies", ACME, "CAD");
    walkIn = customer("Comptant", null, null);
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d, "returnDays": 30,
         "priceAdjustmentDays": 14, "chequeLimit": 500, "minimumDepositPercent": 25}"""
        .formatted(SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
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
    seed.user(U1, "U1", "Admin", ACME).user(U2, "STORE", "Store", ACME);
    seed.member(U1, ACME).member(U2, ACME);
    seed.administrator(U1, ACME);
    seed.st().execute("""
        INSERT INTO sites (id, company_id, code, name, kind, default_location_id, created_by, updated_by, version,
                           country_code, is_enabled, created_at, updated_at) VALUES
          (10, 2, 'STORE', 'Sawmill counter', 'STORE', 1, 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (11, 2, 'DEPOT', 'Depot store', 'STORE', NULL, 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (12, 2, 'WH', 'Warehouse', 'WAREHOUSE', NULL, 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (13, 2, 'CLOSED', 'Closed store', 'STORE', NULL, 2, 2, 0, 'CA', FALSE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (2, 2, 10, 'BROKEN', 'Defective', 'DEFECTIVE', FALSE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP()),
          (3, 2, 10, 'OFF', 'Disabled', 'STOCK', TRUE, NULL, 2, 2, 0, FALSE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (4, 2, 11, 'BAY', 'Loading bay', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (5, 2, 12, 'RACK', 'Rack', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- the setup ----

  @Test
  void aCashierReadsWhatTheTillNeedsWithoutAnyBackOfficePermission() throws Exception {
    Till t = till(true, supervisor);
    assertEquals(403, send("GET", PosModule.TENDER_TYPES_PATH + "/" + stack.idOf("tender_types", ACME, "CASH"), null,
        stack.login("STORE", PASSWORD)).statusCode(), "the store account holds nothing");
    String elsewhere = "E" + code();
    ok(201, send("POST", StaffModule.EMPLOYEES_PATH, "{\"employeeNo\": \"%s\", \"name\": \"%s\", \"homeSiteId\": %d}"
        .formatted(elsewhere, elsewhere, SITE2), admin));
    String here = "E" + code();
    JsonNode left = ok(201, send("POST", StaffModule.EMPLOYEES_PATH,
        "{\"employeeNo\": \"%s\", \"name\": \"%s\", \"homeSiteId\": %d, \"isEnabled\": false}"
            .formatted(here, here, SITE), admin));
    assertFalse(left.get("isEnabled").asBoolean());
    ok(201, send("POST", "/pricing/reason-codes",
        "{\"code\": \"OFFKIND\", \"name\": \"Off\", \"kind\": \"DISCOUNT\", \"isEnabled\": false}", admin));
    ok(201, send("POST", "/pricing/reason-codes",
        "{\"code\": \"SCRATCH\", \"name\": \"Scratched\", \"kind\": \"DISCOUNT\"}", admin));

    JsonNode setup = ok(200, pos("GET", SETUP, t, null));
    assertEquals(store, setup.at("/store/id").asLong());
    assertEquals("MILL", setup.at("/store/code").asText());
    assertEquals(SITE, setup.at("/store/siteId").asLong());
    assertEquals(walkIn, setup.at("/store/walkInCustomerId").asLong());
    assertEquals("CAD", setup.at("/currency/code").asText());
    assertEquals(cad, setup.at("/currency/id").asLong());
    JsonNode settings = setup.get("settings");
    assertEquals(30, settings.get("returnDays").asInt());
    assertEquals(14, settings.get("priceAdjustmentDays").asInt());
    assertEquals("500.00", settings.get("chequeLimit").asText());
    assertEquals(0, new BigDecimal("25").compareTo(new BigDecimal(settings.get("minimumDepositPercent").asText())));
    assertTrue(settings.get("orderChangesAnyStore").asBoolean());
    assertEquals("NONE", settings.get("cardTerminal").asText(), "standalone unless the server says otherwise");

    assertEquals(List.of("CASH", "DEBIT", "VISA", "MC", "CHEQUE"),
        codes(setup.get("tenderTypes")).stream().filter(List.of("CASH", "DEBIT", "VISA", "MC", "CHEQUE")::contains)
            .toList());
    JsonNode cash = setup.get("tenderTypes").get(0);
    assertEquals("CASH", cash.get("kind").asText());
    assertTrue(cash.get("isCounted").asBoolean() && cash.get("givesChange").asBoolean());
    assertFalse(cash.has("glAccountId"), "no account is shown");

    assertTrue(codes(setup.get("reasonCodes")).contains("SCRATCH"));
    assertFalse(codes(setup.get("reasonCodes")).contains("OFFKIND"), "a disabled one");
    setup.get("reasonCodes").forEach(r -> assertTrue(r.hasNonNull("kind") && r.hasNonNull("name"), r.toString()));

    List<String> staff = new ArrayList<>();
    setup.get("salesStaff").forEach(e -> staff.add(e.get("employeeNo").asText()));
    assertTrue(staff.contains(t.employeeNo()), staff.toString());
    assertFalse(staff.contains(elsewhere) || staff.contains(here), "another store's, and a disabled one: " + staff);

    assertFalse(setup.get("taxExemptions").isEmpty());
    assertTrue(setup.get("taxExemptions").get(0).get("numberRequired").isBoolean());
    assertEquals(List.of("YARD"), codes(setup.get("sellableLocations")),
        "the store's: not a defective or disabled one, nor another site's");
  }

  @Test
  void theSetupIsSentAgainOnlyWhenItChanged() throws Exception {
    Till t = till(true, supervisor);
    HttpResponse<String> first = pos("GET", SETUP, t, null);
    String etag = first.headers().firstValue("ETag").orElseThrow();
    HttpResponse<String> same = pos("GET", SETUP, t, etag);
    assertEquals(304, same.statusCode());
    assertTrue(same.body().isEmpty());
    ok(201, send("POST", "/pricing/reason-codes",
        "{\"code\": \"NEWONE\", \"name\": \"New\", \"kind\": \"RETURN\"}", admin));
    HttpResponse<String> changed = pos("GET", SETUP, t, etag);
    assertTrue(codes(ok(200, changed).get("reasonCodes")).contains("NEWONE"));
    assertFalse(etag.equals(changed.headers().firstValue("ETag").orElseThrow()));
  }

  @Test
  void theTillRoutesAreForAPosSessionOnARegister() throws Exception {
    Till t = till(true, supervisor);
    String account = stack.login("STORE", PASSWORD);
    for (String path : List.of(SETUP, PosTillSetupController.CUSTOMERS_PATH + "?search=ab")) {
      assertCode(403, "PERMISSION_DENIED", stack.send("GET", path, null, account, ACME,
          Map.of(DeviceKeys.HEADER, t.key())));
    }
    sql("UPDATE pos_registers SET workstation_id = NULL WHERE id = ?", t.registerId());
    assertCode(409, "NOT_A_REGISTER", pos("GET", SETUP, t, null));
  }

  // ---- customers ----

  @Test
  void customersAreFoundByNumberNameOrPhone() throws Exception {
    Till t = till(true, supervisor);
    long roy = customer("Toitures Roy inc.", "(514) 555-0142", "Laval");
    long royer = customer("Marie Royer", "1 450 555 0199", "Saint-Jean");
    long odd = customer("100% Bois_Franc", null, null);
    long off = customer("Roy Désactivé", null, null);
    sql("UPDATE customers SET is_enabled = FALSE WHERE id = ?", off);

    assertEquals(List.of(royer, roy), found(t, "roy"), "by name; a disabled one is left out");
    assertEquals(List.of(roy), found(t, "inc toit"), "each word, in any order");
    assertEquals(List.of(roy), found(t, "514-555"));
    assertEquals(List.of(roy), found(t, "1 (514) 555.0142"), "the country's 1 aside");
    assertEquals(List.of(royer), found(t, "4505550199"));
    assertEquals(List.of(odd), found(t, "0% b"), "% is a character, not a wildcard");
    assertEquals(List.of(odd), found(t, "s_f"));
    assertEquals(List.of(), found(t, "%%"));

    String no = ok(200, send("GET", "/masterdata/customers/" + royer, null, admin)).get("customerNo").asText();
    // a customer whose name holds that number comes after the one it belongs to
    long named = customer("AAA voir " + no, null, null);
    assertEquals(List.of(royer, named), found(t, no.toLowerCase()));

    JsonNode hit = ok(200, search(t, "toitures")).get("data").get(0);
    assertEquals("Toitures Roy inc.", hit.get("name").asText());
    assertEquals("(514) 555-0142", hit.get("phone").asText());
    assertEquals("Laval", hit.get("city").asText());
    assertEquals(5, hit.size(), "id, customerNo, name, phone, city and no more: " + hit);
    assertEquals(1, ok(200, pos("GET", PosTillSetupController.CUSTOMERS_PATH + "?search=roy&limit=1", t, null))
        .get("data").size());
  }

  @Test
  void aCustomerSearchNeedsTwoCharacters() throws Exception {
    Till t = till(true, supervisor);
    assertEquals(List.of("search:REQUIRED"), errors(pos("GET", PosTillSetupController.CUSTOMERS_PATH, t, null)));
    assertEquals(List.of("search:TOO_SHORT"), errors(search(t, "a ")));
    assertEquals(List.of("search:TOO_LONG"), errors(search(t, "a".repeat(101))));
    assertEquals(400, pos("GET", PosTillSetupController.CUSTOMERS_PATH + "?search=ab&limit=51", t, null)
        .statusCode());
  }

  @Test
  void theCartNamesItsCustomerWhateverTheAccountMayRead() throws Exception {
    Till t = till(true, supervisor);
    ok(200, post(PosDrawerController.DRAWER_PATH + "/open", t, "{}"));
    long buyer = customer("Rénovations Côté", null, null);
    JsonNode cart = ok(201, post("/pos/carts", t, "{\"customerId\": %d}".formatted(buyer))).get("cart");
    assertEquals("Rénovations Côté", cart.at("/_refs/customerId/subtitle").asText(), cart.toString());
    assertEquals(buyer, cart.at("/_refs/customerId/id").asLong());
    assertTrue(cart.at("/_refs/customerId/title").asText().startsWith("CA"));
    assertFalse(cart.at("/_refs/customerId").has("disabled"));
    sql("UPDATE customers SET is_enabled = FALSE WHERE id = ?", buyer);
    JsonNode again = ok(200, pos("GET", "/pos/carts/current", t, null)).get("cart");
    assertTrue(again.at("/_refs/customerId/disabled").asBoolean());
    // a conflict's current cart names it too
    HttpResponse<String> stale = stack.send("PATCH", "/pos/carts/" + id(cart), """
        {"version": %d, "note": "x"}""".formatted(cart.get("version").asLong() + 5), t.token(), ACME,
        Map.of(DeviceKeys.HEADER, t.key()));
    assertEquals(409, stale.statusCode(), stale.body());
    assertEquals("Rénovations Côté", MySqlTestStack.json(stale).at("/current/_refs/customerId/subtitle").asText());
  }

  // ---- stock (step 9i) ----

  @Test
  void theStockHereAndElsewhereIsReadWithoutAnyBackOfficePermission() throws Exception {
    Till t = till(true, supervisor);
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    long held = product("P-HELD", "INVENTORY", category);
    long oversold = product("P-OVER", "INVENTORY", category);
    long nowhere = product("P-NONE", "INVENTORY", category);
    long service = product("P-CUT", "SERVICE", category);
    balance(held, 1, "10", "4");
    balance(held, 2, "50", "0"); // defective: not to sell
    balance(held, 4, "3", "0");
    balance(held, 5, "120", "20");
    balance(oversold, 1, "-2", "0");
    balance(oversold, 5, "7", "0");
    ok(201, send("POST", "/inventory/product-sites", """
        {"productId": %d, "siteId": %d, "replenishment": "TRANSFER", "replenishedFromSiteId": %d,
         "leadTimeDays": 2}""".formatted(oversold, SITE, WAREHOUSE), admin));

    JsonNode answer = ok(200, post(PosTillSetupController.AVAILABILITY_PATH, t,
        "{\"productIds\": [%d, %d, %d, %d, %d, 999999]}".formatted(oversold, held, service, nowhere, held)));
    assertEquals(SITE, answer.get("siteId").asLong());
    List<Long> products = new ArrayList<>();
    answer.get("data").forEach(p -> products.add(p.get("productId").asLong()));
    assertEquals(List.of(oversold, held, nowhere), products,
        "in the order asked, once; no service, no unknown product");

    JsonNode over = answer.get("data").get(0);
    assertEquals("0", over.get("available").asText(), "never below zero");
    assertEquals(List.of("DEPOT:true:0", "WH:false:7"), others(over));
    assertEquals("TRANSFER", over.at("/nextReceipt/source").asText());
    assertEquals("WH", over.at("/nextReceipt/fromSiteCode").asText());
    assertEquals(LocalDate.parse(answer.get("workDate").asText()).plusDays(2),
        LocalDate.parse(over.at("/nextReceipt/date").asText()));

    JsonNode here = answer.get("data").get(1);
    assertEquals("6", here.get("available").asText(), "less what orders hold");
    assertEquals(List.of("DEPOT:true:3", "WH:false:100"), others(here));
    assertTrue(here.get("nextReceipt").isNull());
    assertTrue(answer.get("data").get(2).get("nextReceipt").isNull(), "nothing says when");

    assertTrue(ok(200, post(PosTillSetupController.AVAILABILITY_PATH, t, "{\"productIds\": [%d]}".formatted(service)))
        .get("data").isEmpty());
  }

  @Test
  void theStocksRefusals() throws Exception {
    Till t = till(true, supervisor);
    String path = PosTillSetupController.AVAILABILITY_PATH;
    for (String body : List.of("", "{}", "{\"productIds\": []}")) {
      assertEquals(List.of("productIds:REQUIRED"), errors(post(path, t, body)));
    }
    assertEquals(List.of("productIds[1]:REQUIRED"), errors(post(path, t, "{\"productIds\": [1, null]}")));
    assertEquals(List.of("productIds:TOO_MANY"), errors(post(path, t,
        "{\"productIds\": " + LongStream.rangeClosed(1, 201).boxed().toList() + "}")));
    assertEquals(400, post(path, t, "{\"productIds\": [\"x\"]}").statusCode());
    assertCode(403, "PERMISSION_DENIED", stack.send("POST", path, "{\"productIds\": [1]}",
        stack.login("STORE", PASSWORD), ACME, Map.of(DeviceKeys.HEADER, t.key())));
    sql("UPDATE pos_registers SET workstation_id = NULL WHERE id = ?", t.registerId());
    assertCode(409, "NOT_A_REGISTER", post(path, t, "{\"productIds\": [1]}"));
  }

  // ---- helpers ----

  private static long product(String productNo, String type, long category) throws Exception {
    return id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "%s", "name": "%s", "type": "%s", "unitAmount": "1.00", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}""".formatted(productNo, productNo, type,
        cad, stack.idOf("units_of_measure", ACME, "UN"), category), admin)));
  }

  private static void balance(long product, long location, String onHand, String reserved) throws SQLException {
    sql("""
        INSERT INTO inventory_balances (company_id, product_id, location_id, on_hand, reserved, value, version,
                                        updated_at, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, 0, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), ?)""", ACME, product, location,
        new BigDecimal(onHand), new BigDecimal(reserved), U1);
  }

  /** The other sites as "code:isStore:available". */
  private static List<String> others(JsonNode stock) {
    List<String> out = new ArrayList<>();
    stock.get("others").forEach(s -> out.add(s.get("code").asText() + ":" + s.get("isStore").asBoolean() + ":"
        + s.get("available").asText()));
    return out;
  }

  private static long customer(String name, String phone, String city) throws Exception {
    return id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "%s", "phone": %s, "city": %s, "currencyId": %d, "countryCode": "CA", "provinceCode": "QC",
         "postalCode": "H2X 1Y4"}""".formatted(name, quoted(phone), quoted(city), cad), admin)));
  }

  private static String quoted(String text) {
    return text == null ? "null" : "\"" + text + "\"";
  }

  private static HttpResponse<String> search(Till t, String text) throws Exception {
    return pos("GET", PosTillSetupController.CUSTOMERS_PATH + "?search="
        + URLEncoder.encode(text, StandardCharsets.UTF_8), t, null);
  }

  private static List<Long> found(Till t, String text) throws Exception {
    List<Long> out = new ArrayList<>();
    ok(200, search(t, text)).get("data").forEach(c -> out.add(c.get("id").asLong()));
    return out;
  }

  private static List<String> codes(JsonNode rows) {
    List<String> out = new ArrayList<>();
    rows.forEach(r -> out.add(r.get("code").asText()));
    return out;
  }

  /** With the ETag the till kept, if any. */
  private static HttpResponse<String> pos(String method, String path, Till t, String etag) throws Exception {
    Map<String, String> headers = new HashMap<>();
    headers.put(DeviceKeys.HEADER, t.key());
    if (etag != null) {
      headers.put("If-None-Match", etag);
    }
    return stack.send(method, path, null, t.token(), ACME, headers);
  }

  private static HttpResponse<String> post(String path, Till t, String body) throws Exception {
    return stack.send("POST", path, body, t.token(), ACME, Map.of(DeviceKeys.HEADER, t.key()));
  }

  private record Till(long workstationId, String key, long registerId, String registerCode, String token,
      String employeeNo) {
  }

  /**
   * A paired workstation of the store with a wired drawer, its register
   * (with a drawer on the till account, or none), and an employee with this
   * POS role signed in on it.
   */
  private static Till till(boolean drawer, long posRole) throws Exception {
    String code = code();
    JsonNode w = ok(201, send("POST", WorkstationController.PATH, "{\"code\": \"%s\", \"siteId\": %d}"
        .formatted(code, SITE), admin));
    long workstation = id(w);
    String key = ok(200, send("POST", WorkstationController.PATH + "/" + workstation + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "win", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID(), code), admin)).get("deviceKey").asText();
    sql("UPDATE workstations SET cash_drawer = 'RECEIPT_PRINTER' WHERE id = ?", workstation);
    JsonNode register = ok(201, send("POST", PosModule.REGISTERS_PATH, drawer ? """
        {"code": "%s", "name": "Till", "storeId": %d, "workstationId": %d, "cashAccountId": %d}"""
        .formatted(code, store, workstation, till) : """
        {"code": "%s", "name": "Tablet", "storeId": %d, "workstationId": %d, "hasCashDrawer": false}"""
        .formatted(code, store, workstation), admin));
    String employeeNo = "E" + code;
    long employee = id(ok(201, send("POST", StaffModule.EMPLOYEES_PATH, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %d}"""
        .formatted(employeeNo, employeeNo, SITE, posRole), admin)));
    ok(200, send("POST", StaffModule.EMPLOYEES_PATH + "/" + employee + "/pin", "{\"pin\": \"" + PIN + "\"}", admin));
    String account = stack.login("STORE", PASSWORD);
    String token = ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "%s", "pin": "%s"}""".formatted(employeeNo, PIN), account, ACME,
        Map.of(DeviceKeys.HEADER, key))).get("token").asText();
    return new Till(workstation, key, id(register), code, token, employeeNo);
  }


  /** The account's balance over the entries of the session and its movements. */
  private static BigDecimal balance(long account, long sessionId) {
    Object v = row("""
        SELECT SUM(l.debit - l.credit) FROM gl_journal_lines l JOIN gl_journal_entries e ON e.id = l.entry_id
        WHERE l.account_id = ? AND (
          (e.source_type = 'pos.session' AND e.source_id = ?)
          OR (e.source_type = 'pos.cash-movement'
              AND e.source_id IN (SELECT id FROM pos_cash_movements WHERE session_id = ?)))""",
        account, sessionId, sessionId);
    return ((BigDecimal) v).setScale(2);
  }

  private static long account(String accountNo) {
    return stack.idOf("gl_accounts", "account_no", ACME, accountNo);
  }

  private static String code() {
    return "D" + (++codes);
  }

  private static Object row(String sql, Object... params) {
    try (var c = stack.dataSource().getConnection(); var ps = c.prepareStatement(sql)) {
      for (int i = 0; i < params.length; i++) {
        ps.setObject(i + 1, params[i]);
      }
      try (var rs = ps.executeQuery()) {
        assertTrue(rs.next(), sql);
        return rs.getObject(1);
      }
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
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
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out.stream().sorted().toList();
  }
}
