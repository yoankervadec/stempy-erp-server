package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationController;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;

/**
 * The POS setup (docs/ARCHITECTURE.md §33.2, §33.5, §33.15 step 4a) against
 * MySQL: what the pos profile gives, the setup's, tender types', stores' and
 * registers' rules, and the back office permissions (posAdmin.*).
 */
class PosSetupMySqlTest {

  private static final String PASSWORD = "test-password";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2, U1 = 2, U2 = 3;
  /** Sites: a store with a default location, a store without one, a warehouse. */
  private static final long STORE = 10, BARE_STORE = 11, WAREHOUSE = 12;

  private static MySqlTestStack stack;
  private static String admin; // U1: ADMINISTRATOR
  private static String reader; // U2: posAdmin.store.read only
  private static long cad, walkIn, disabledCustomer, staff, disabledStaff, till, card;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosSetupMySqlTest.class, AuthSettings.defaults(), PosSetupMySqlTest::seed);
    stack.users().setPassword("U1", PASSWORD.toCharArray());
    stack.users().setPassword("U2", PASSWORD.toCharArray());
    admin = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    cad = stack.idOf("currencies", ACME, "CAD");
    walkIn = customer("Walk-in", true);
    disabledCustomer = customer("Gone", false);
    staff = stack.idOf("employees", "employee_no", ACME, "S1");
    disabledStaff = stack.idOf("employees", "employee_no", ACME, "S2");
    till = account("1015");
    card = account("1030");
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
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Reader", ACME);
    seed.member(U1, ACME).member(U2, ACME);
    seed.role(ACME, 11, "POS_READER", List.of("posAdmin.store.read"));
    seed.administrator(U1, ACME).assign(U2, ACME, 11);
    seed.st().execute("""
        INSERT INTO sites (id, company_id, code, name, kind, default_location_id, created_by, updated_by, version,
                           country_code, is_enabled, created_at, updated_at) VALUES
          (10, 2, 'MILL', 'Sawmill counter', 'STORE', 1, 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (11, 2, 'BARE', 'Bare store', 'STORE', NULL, 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (12, 2, 'WH', 'Warehouse', 'WAREHOUSE', NULL, 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.employee(ACME, "S1", "Staff 1", null).employee(ACME, "S2", "Staff 2", null, "is_enabled", false);
  }

  // ---- the pos profile ----

  @Test
  void thePosProfileGivesTheAccountsTheSetupTheTendersAndTwoPosRoles() throws Exception {
    JsonNode setups = ok(200, send("QUERY", PosModule.SETUP_PATH, "{}", admin)).get("data");
    assertEquals(1, setups.size());
    JsonNode setup = setups.get(0);
    assertEquals(account("1016"), setup.get("safeAccountId").asLong());
    assertEquals(account("5900"), setup.get("overShortAccountId").asLong());
    assertEquals(account("5910"), setup.get("roundingAccountId").asLong());
    assertEquals(account("2400"), setup.get("depositsAccountId").asLong());

    JsonNode tenders = ok(200, send("QUERY", PosModule.TENDER_TYPES_PATH, "{}", admin)).get("data");
    List<JsonNode> profile = new ArrayList<>();
    tenders.forEach(t -> {
      if (!t.get("code").asText().startsWith("P")) { // not one another test made
        profile.add(t);
      }
    });
    assertEquals(List.of("CASH", "DEBIT", "VISA", "MC", "CHEQUE", "ACCOUNT"),
        profile.stream().map(t -> t.get("code").asText()).toList(), "by sort order");
    JsonNode cash = profile.get(0);
    assertTrue(cash.get("glAccountId").isNull());
    assertTrue(cash.get("isCounted").asBoolean() && cash.get("opensDrawer").asBoolean()
        && cash.get("givesChange").asBoolean() && cash.get("mayRefund").asBoolean());
    JsonNode debit = profile.get(1);
    assertEquals(card, debit.get("glAccountId").asLong());
    assertTrue(debit.get("isCounted").asBoolean());
    assertFalse(debit.get("opensDrawer").asBoolean() || debit.get("givesChange").asBoolean());
    JsonNode onAccount = profile.get(5); // step 7c1: no account, nothing to count, no drawer
    assertTrue(onAccount.get("glAccountId").isNull());
    assertFalse(onAccount.get("isCounted").asBoolean() || onAccount.get("opensDrawer").asBoolean()
        || onAccount.get("givesChange").asBoolean());
    JsonNode cheque = profile.get(4);
    assertTrue(cheque.get("opensDrawer").asBoolean());
    assertFalse(cheque.get("givesChange").asBoolean());

    stack.idOf("pos_roles", ACME, "CASHIER");
    stack.idOf("pos_roles", ACME, "SUPERVISOR");
    // a senior cashier takes a cheque above the store's limit without asking
    long senior = stack.idOf("pos_roles", ACME, "SENIOR_CASHIER");
    try (var c = stack.dataSource().getConnection(); var ps = c.prepareStatement(
        "SELECT COUNT(*) FROM pos_role_permissions WHERE pos_role_id = ? AND permission = 'pos.cheque.overLimit'")) {
      ps.setLong(1, senior);
      try (var rs = ps.executeQuery()) {
        assertTrue(rs.next() && rs.getInt(1) == 1, "SENIOR_CASHIER holds pos.cheque.overLimit");
      }
    }

    // the till's reason codes, two or three of each kind it asks for
    java.util.Map<String, String> reasons = new java.util.TreeMap<>();
    ok(200, send("QUERY", "/pricing/reason-codes", "{\"limit\": 200}", admin)).get("data")
        .forEach(r -> reasons.put(r.get("code").asText(), r.get("kind").asText()));
    java.util.Map<String, String> expected = java.util.Map.ofEntries(java.util.Map.entry("ERROR", "VOID"),
        java.util.Map.entry("CUST_CANCEL", "VOID"), java.util.Map.entry("DAMAGED", "DISCOUNT"),
        java.util.Map.entry("CONTRACTOR", "DISCOUNT"), java.util.Map.entry("GOODWILL", "DISCOUNT"),
        java.util.Map.entry("PRICE_MATCH", "PRICE_OVERRIDE"), java.util.Map.entry("WRONG_LABEL", "PRICE_OVERRIDE"),
        java.util.Map.entry("QUOTED", "PAST_PRICE"), java.util.Map.entry("MISSED_PRICE", "PAST_PRICE"),
        java.util.Map.entry("ADD_CHANGE", "PAID_IN"),
        java.util.Map.entry("DELIVERY", "PAID_OUT"), java.util.Map.entry("SUPPLIES", "PAID_OUT"),
        java.util.Map.entry("CHANGE", "NO_SALE"), java.util.Map.entry("DRAWER_CHECK", "NO_SALE"),
        java.util.Map.entry("ORD_CUSTOMER", "ORDER_CANCEL"), java.util.Map.entry("ORD_SUPPLY", "ORDER_CANCEL"));
    expected.forEach((code, kind) -> assertEquals(kind, reasons.get(code), code + " in " + reasons));
  }

  @Test
  void onlyAPaidInOrPaidOutReasonHasAnAccount() throws Exception {
    String reasons = "/pricing/reason-codes";
    String body = "{\"code\": \"%s\", \"name\": \"R\", \"kind\": \"%s\", \"glAccountId\": %d}";
    long expense = account("5100");
    assertEquals(List.of("glAccountId:REASON_TAKES_NO_ACCOUNT"), errors(send("POST", reasons,
        body.formatted("RA", "NO_SALE", expense), admin)));
    long closed = account("1098", "{\"accountNo\": \"1098\", \"name\": \"Closed\", \"accountType\": \"ASSET\","
        + " \"isEnabled\": false}");
    assertEquals(List.of("glAccountId:ACCOUNT_DISABLED"), errors(send("POST", reasons,
        body.formatted("RA", "PAID_IN", closed), admin)));
    long heading = account("1097", "{\"accountNo\": \"1097\", \"name\": \"Heading\", \"accountType\": \"ASSET\","
        + " \"isHeading\": true}");
    assertEquals(List.of("glAccountId:HEADING_ACCOUNT"), errors(send("POST", reasons,
        body.formatted("RA", "PAID_OUT", heading), admin)));

    // a kind that takes none needs the account cleared first
    JsonNode reason = ok(201, send("POST", reasons, body.formatted("RA", "PAID_OUT", expense), admin));
    assertEquals(expense, reason.get("glAccountId").asLong());
    String path = reasons + "/" + id(reason);
    assertEquals(List.of("glAccountId:REASON_TAKES_NO_ACCOUNT"), errors(send("PATCH", path,
        "{\"version\": %d, \"kind\": \"VOID\"}".formatted(reason.get("version").asLong()), admin)));
    ok(200, send("PATCH", path, "{\"version\": %d, \"kind\": \"VOID\", \"glAccountId\": null}"
        .formatted(reason.get("version").asLong()), admin));
  }

  @Test
  void aCompanyHasOnePosSetup() throws Exception {
    HttpResponse<String> second = send("POST", PosModule.SETUP_PATH, "{}", admin);
    assertEquals(409, second.statusCode(), second.body());
    assertEquals("POS_SETUP_EXISTS", MySqlTestStack.json(second).get("code").asText());
  }

  // ---- tender types ----

  @Test
  void onlyCashGivesChangeAndOnlyCashHasNoAccount() throws Exception {
    assertEquals(List.of("givesChange:CHANGE_ONLY_CASH", "glAccountId:ACCOUNT_REQUIRED"), errors(send("POST",
        PosModule.TENDER_TYPES_PATH, """
            {"code": "%s", "name": "Amex", "kind": "CARD", "givesChange": true}""".formatted(code()), admin)));
    assertEquals(List.of("glAccountId:CASH_HAS_NO_ACCOUNT"), errors(send("POST", PosModule.TENDER_TYPES_PATH, """
        {"code": "%s", "name": "US cash", "kind": "CASH", "glAccountId": %d}""".formatted(code(), till), admin)));
    long closed = account("1099", "{\"accountNo\": \"1099\", \"name\": \"Closed\", \"accountType\": \"ASSET\","
        + " \"isEnabled\": false}");
    assertEquals(List.of("glAccountId:ACCOUNT_DISABLED"), errors(send("POST", PosModule.TENDER_TYPES_PATH, """
        {"code": "%s", "name": "Amex", "kind": "CARD", "glAccountId": %d}""".formatted(code(), closed), admin)));

    // flags given are kept, those left out follow the kind
    JsonNode gift = ok(201, send("POST", PosModule.TENDER_TYPES_PATH, """
        {"code": "%s", "name": "Gift card", "kind": "GIFT_CARD", "glAccountId": %d, "mayRefund": false}"""
        .formatted(code(), account("2400")), admin));
    assertFalse(gift.get("mayRefund").asBoolean());
    assertFalse(gift.get("isCounted").asBoolean() || gift.get("opensDrawer").asBoolean());
    assertEquals(0, gift.get("sortOrder").asLong());
    // and a card can't become cash
    HttpResponse<String> kind = send("PATCH", PosModule.TENDER_TYPES_PATH + "/" + id(gift), """
        {"version": %d, "kind": "CASH"}""".formatted(gift.get("version").asLong()), admin);
    assertEquals(422, kind.statusCode(), kind.body());
  }

  // ---- stores ----

  @Test
  void aStoreIsAStoreSiteWithADefaultLocationAndEnabledPeople() throws Exception {
    assertEquals(List.of("siteId:NOT_A_STORE"), errors(store(WAREHOUSE, walkIn, null)));
    assertEquals(List.of("siteId:SITE_WITHOUT_DEFAULT_LOCATION"), errors(store(BARE_STORE, walkIn, null)));
    assertEquals(List.of("defaultSalesStaffId:SALES_STAFF_DISABLED", "walkInCustomerId:CUSTOMER_DISABLED"),
        errors(store(STORE, disabledCustomer, disabledStaff)));

    JsonNode store = ok(201, store(STORE, walkIn, staff));
    assertEquals(30, store.get("returnDays").asLong());
    assertEquals(14, store.get("priceAdjustmentDays").asLong());
    assertTrue(store.get("isEnabled").asBoolean());
    assertEquals(List.of("siteId:ALREADY_EXISTS"), errors(store(STORE, walkIn, null)), "one store per site");

    // the walk-in customer stays while a store sells to them
    HttpResponse<String> delete = send("DELETE", "/masterdata/customers/" + walkIn + "?version=0", null, admin);
    assertEquals(409, delete.statusCode(), delete.body());

    // a register's workstation is at its store
    long here = workstation(STORE);
    long elsewhere = workstation(BARE_STORE);
    assertEquals(List.of("workstationId:WORKSTATION_OF_ANOTHER_STORE"), errors(register(id(store), elsewhere,
        till)));
    assertEquals(List.of("cashAccountId:CASH_ACCOUNT_REQUIRED"), errors(register(id(store), here, null)));
    JsonNode register = ok(201, register(id(store), here, till));
    assertTrue(register.get("hasCashDrawer").asBoolean());
    assertEquals(List.of("workstationId:ALREADY_EXISTS"), errors(register(id(store), here, till)),
        "one register per workstation");
    // without a drawer, no till; without a workstation, set up but selling nowhere
    ok(201, send("POST", PosModule.REGISTERS_PATH, """
        {"code": "%s", "name": "Yard tablet", "storeId": %d, "hasCashDrawer": false}"""
        .formatted(code(), id(store)), admin));

    // the reader sees stores, and nothing else of the setup
    assertEquals(200, send("GET", PosModule.STORES_PATH + "/" + id(store), null, reader).statusCode());
    assertEquals(403, send("GET", PosModule.REGISTERS_PATH + "/" + id(register), null, reader).statusCode());
    assertEquals(403, store(STORE, walkIn, null, reader).statusCode());
  }

  // ---- helpers ----

  private static HttpResponse<String> store(long site, long customer, Long salesStaff) throws Exception {
    return store(site, customer, salesStaff, admin);
  }

  private static HttpResponse<String> store(long site, long customer, Long salesStaff, String token)
      throws Exception {
    return send("POST", PosModule.STORES_PATH, """
        {"code": "%s", "name": "Store", "siteId": %d, "walkInCustomerId": %d, "defaultSalesStaffId": %s}"""
        .formatted(code(), site, customer, salesStaff), token);
  }

  private static HttpResponse<String> register(long store, long workstation, Long cashAccount) throws Exception {
    return send("POST", PosModule.REGISTERS_PATH, """
        {"code": "%s", "name": "Till", "storeId": %d, "workstationId": %d, "cashAccountId": %s}"""
        .formatted(code(), store, workstation, cashAccount), admin);
  }

  private static long workstation(long site) throws Exception {
    return id(ok(201, send("POST", WorkstationController.PATH, """
        {"code": "%s", "siteId": %d}""".formatted(code(), site), admin)));
  }

  private static long customer(String name, boolean enabled) throws Exception {
    return id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "%s", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4",
         "isEnabled": %b}""".formatted(name, cad, enabled), admin)));
  }

  private static long account(String accountNo) {
    return stack.idOf("gl_accounts", "account_no", ACME, accountNo);
  }

  private static long account(String accountNo, String body) throws Exception {
    ok(201, send("POST", "/gl/accounts", body, admin));
    return account(accountNo);
  }

  private static String code() {
    return "P" + (++codes);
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

  /** A 422's errors as "field:CODE", sorted. */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out.stream().sorted().toList();
  }
}
