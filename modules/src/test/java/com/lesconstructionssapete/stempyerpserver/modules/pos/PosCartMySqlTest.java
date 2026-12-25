package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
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
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;

/**
 * The cart (docs/ARCHITECTURE.md §33.4, §33.15 step 4c) against MySQL: scans
 * coalesced into lines, prices and Quebec taxes, availability warnings,
 * changes as a document, suspend and resume, voids and their permission, the
 * drawer's close, another register, the register catalog and the back
 * office's view.
 */
class PosCartMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the store's account. */
  private static final long U1 = 2, U2 = 3;
  private static final long SITE = 10, YARD = 1;
  private static final String CARTS = PosCartController.CARTS_PATH;
  private static final String DRAWER = PosDrawerController.DRAWER_PATH;

  private static MySqlTestStack stack;
  private static String admin;
  private static long store, till, supervisor, cashier;
  private static long cash, debit, visa, mc, cheque;
  private static long plank, service, disabled;
  private static int codes;
  private static final Map<Long, String> PRODUCT_NOS = new HashMap<>();

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosCartMySqlTest.class, AuthSettings.defaults(), PosCartMySqlTest::seed);
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = stack.idOf("gl_accounts", "account_no", ACME, "1015");
    cash = stack.idOf("tender_types", ACME, "CASH");
    debit = stack.idOf("tender_types", ACME, "DEBIT");
    visa = stack.idOf("tender_types", ACME, "VISA");
    mc = stack.idOf("tender_types", ACME, "MC");
    cheque = stack.idOf("tender_types", ACME, "CHEQUE");
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cashier = stack.idOf("pos_roles", ACME, "CASHIER");
    long cad = stack.idOf("currencies", ACME, "CAD");
    long walkIn = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Walk-in", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"}"""
        .formatted(cad), admin)));
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"MISTAKE\", \"name\": \"Mistake\", \"kind\": \"VOID\"}",
        admin));
    ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"DISC\", \"name\": \"Disc\", \"kind\": \"DISCOUNT\"}",
        admin));
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    plank = product("P-1", "2x6x12", "INVENTORY", "10.00", true, cad, unit, category);
    service = product("P-2", "Cutting", "SERVICE", "2.50", true, cad, unit, category);
    disabled = product("P-3", "Old plank", "INVENTORY", "5.00", false, cad, unit, category);
    ok(201, send("POST", "/masterdata/product-barcodes", "{\"productId\": %d, \"barcode\": \"PLANK-1\"}"
        .formatted(plank), admin));
    ok(201, send("POST", "/masterdata/product-barcodes", """
        {"productId": %d, "barcode": "CASE-1", "quantity": 6}""".formatted(plank), admin));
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
    seed.role(ACME, 11, "STORE", List.of("devices.storeAccount.read"));
    seed.administrator(U1, ACME).assign(U2, ACME, 11);
    seed.st().execute("""
        INSERT INTO sites (id, company_id, code, name, kind, default_location_id, created_by, updated_by, version,
                           province_code, country_code, is_enabled, created_at, updated_at) VALUES
          (10, 2, 'STORE', 'Sawmill counter', 'STORE', 1, 2, 2, 0, 'QC', 'CA', TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- scans, prices, taxes ----

  @Test
  void scansCoalesceIntoLinesPricedAndTaxedAtTheStore() throws Exception {
    Till t = openTill(supervisor);
    JsonNode started = ok(201, pos("POST", CARTS, t, "{}"));
    JsonNode cart = started.get("cart");
    long id = id(cart);
    assertEquals("OPEN", cart.get("status").asText());
    assertEquals("CA-QC", cart.get("placeOfSupply").asText());
    assertEquals(YARD, cart.get("locationId").asLong());
    assertEquals(t.employeeId(), cart.get("salesStaffId").asLong(), "the cashier is the default sales staff");
    assertEquals(0, cart.get("lines").size());
    assertCode(409, "CART_ALREADY_OPEN", pos("POST", CARTS, t, "{}"));
    assertEquals(id, id(ok(200, pos("GET", CARTS + "/current", t, null)).get("cart")));

    // one burst of scans: the plank twice and a case of 6 make one line of 8
    JsonNode scanned = ok(200, pos("POST", CARTS + "/" + id + "/scans", t, """
        {"scans": [{"code": "PLANK-1"}, {"code": "PLANK-1"}, {"code": "CASE-1"}, {"code": "NOPE"},
                   {"code": "P-2", "quantity": 2}, {"code": "P-3"}]}"""));
    assertEquals(List.of("scans[3].code:UNKNOWN_CODE", "scans[5].code:PRODUCT_DISABLED"),
        problems(scanned.get("rejected")));
    cart = scanned.get("cart");
    assertEquals(List.of("P-1:8:10.0000:80.00", "P-2:2:2.5000:5.00"), lines(cart));
    JsonNode first = cart.get("lines").get(0);
    assertEquals("PLANK-1", first.get("barcode").asText());
    assertEquals("1", plain(first.get("unitQuantity")));
    assertEquals("1", plain(first.get("stockQuantity")));
    assertEquals("SALE", first.get("lineKind").asText());
    assertEquals("85.00", money(cart.get("subtotal")));
    assertEquals("4.25", money(cart.get("gstAmount")));
    assertEquals("8.48", money(cart.get("qstAmount")));
    assertEquals("97.73", money(cart.get("total")));
    // no stock at the store yet: a warning, never a refusal
    assertEquals(List.of("lines[0].quantity:NOT_AVAILABLE"), problems(scanned.get("warnings")));
    assertEquals("Quantité de P-1 disponible à STORE : 0", scanned.at("/warnings/0/message").asText());

    // more of an existing line adds to it; with stock, no warning
    opening(plank, "100");
    scanned = ok(200, pos("POST", CARTS + "/" + id + "/scans", t, "{\"scans\": [{\"code\": \"P-1\"}]}"));
    assertEquals(List.of("P-1:9:10.0000:90.00", "P-2:2:2.5000:5.00"), lines(scanned.get("cart")));
    assertTrue(scanned.get("warnings").isEmpty(), scanned.toString());
    assertTrue(scanned.get("rejected").isEmpty());

    // a document change: a quantity, a line found by search, the note
    cart = scanned.get("cart");
    JsonNode changed = ok(200, pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "note": "Truck at door 2", "lines": [{"id": %d}, {"id": %d, "quantity": 3},
         {"productId": %d, "quantity": 1}]}""".formatted(cart.get("version").asLong(), id(cart.get("lines").get(0)),
        id(cart.get("lines").get(1)), service))).get("cart");
    assertEquals(List.of("P-1:9:10.0000:90.00", "P-2:3:2.5000:7.50", "P-2:1:2.5000:2.50"), lines(changed));
    assertEquals("Truck at door 2", changed.get("note").asText());
    JsonNode stale = MySqlTestStack.json(assertStatus(409, pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "note": "Stale"}""".formatted(cart.get("version").asLong()))));
    assertEquals("VERSION_CONFLICT", stale.get("code").asText());
    assertEquals(changed.get("version").asLong(), stale.get("current").get("version").asLong());

    // a price of its own takes a reason (§33.15 step 4f)
    assertEquals(List.of("lines[0].priceOverrideReasonCode:REQUIRED"), errors(pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "lines": [{"id": %d, "unitPrice": 1}, {"id": %d}, {"id": %d}]}""".formatted(
        changed.get("version").asLong(), id(changed.get("lines").get(0)), id(changed.get("lines").get(1)),
        id(changed.get("lines").get(2))))));
    assertEquals(List.of("lines[0].quantity:MUST_BE_POSITIVE"), errors(pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "lines": [{"id": %d, "quantity": 0}]}""".formatted(changed.get("version").asLong(),
        id(changed.get("lines").get(0))))));
    assertEquals(List.of("registerId:READ_ONLY"), errors(pos("POST", CARTS, t, "{\"registerId\": 1}")));

    // the till can't close its drawer over it
    assertCode(409, "OPEN_CART", pos("POST", DRAWER + "/close", t, close("0.00", "0")));
  }

  @Test
  void aRetriedScanAddsOnce() throws Exception {
    Till t = openTill(supervisor);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    String key = UUID.randomUUID().toString();
    String body = "{\"scans\": [{\"code\": \"PLANK-1\"}, {\"code\": \"NOPE\"}]}";
    HttpResponse<String> first = pos("POST", CARTS + "/" + id + "/scans", t, body, key);
    assertEquals(200, first.statusCode(), first.body());
    HttpResponse<String> again = pos("POST", CARTS + "/" + id + "/scans", t, body, key);
    assertEquals(200, again.statusCode(), again.body());
    assertEquals("true", again.headers().firstValue(PosDrawerController.REPLAYED_HEADER).orElse(null));
    JsonNode replayed = MySqlTestStack.json(again);
    assertEquals(List.of("P-1:1:10.0000:10.00"), lines(replayed.get("cart")));
    assertEquals(List.of("scans[1].code:UNKNOWN_CODE"), problems(replayed.get("rejected")));
    assertCode(409, "IDEMPOTENCY_KEY_REUSED", pos("POST", CARTS + "/" + id + "/scans", t,
        "{\"scans\": [{\"code\": \"P-2\"}]}", key));
  }

  // ---- suspend, resume, void ----

  @Test
  void aSuspendedCartWaitsForAnyRegisterOfTheStore() throws Exception {
    Till t = openTill(supervisor);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    assertCode(409, "EMPTY_CART", pos("POST", CARTS + "/" + id + "/suspend", t, null));
    scan(t, id, "PLANK-1");
    JsonNode suspended = ok(200, pos("POST", CARTS + "/" + id + "/suspend", t, "{\"note\": \"Back in 5\"}"))
        .get("cart");
    assertEquals("SUSPENDED", suspended.get("status").asText());
    assertEquals("Back in 5", suspended.get("note").asText());
    assertEquals(t.employeeId(), suspended.get("suspendedByEmployeeId").asLong());
    assertCode(404, "NO_OPEN_CART", pos("GET", CARTS + "/current", t, null));
    assertCode(409, "CART_NOT_OPEN", pos("POST", CARTS + "/" + id + "/scans", t,
        "{\"scans\": [{\"code\": \"P-1\"}]}"));
    JsonNode list = ok(200, pos("GET", CARTS + "/suspended", t, null)).get("data");
    JsonNode mine = find(list, id);
    assertEquals("Back in 5", mine.get("note").asText());
    assertEquals(1, mine.get("lines").asInt());
    assertEquals(t.registerCode(), mine.get("register").get("code").asText());

    // the register starts another; an empty one is dropped without a reason or pos.transaction.void
    long other = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    assertCode(409, "CART_ALREADY_OPEN", pos("POST", CARTS + "/" + id + "/resume", t, null));
    JsonNode dropped = ok(200, pos("POST", CARTS + "/" + other + "/void", t, null)).get("cart");
    assertEquals("VOIDED", dropped.get("status").asText());
    assertTrue(dropped.get("voidReasonCode").isNull());

    // another register of the store sees it, can't change it while it is open elsewhere, and resumes it
    Till t2 = openTill(supervisor);
    JsonNode resumed = ok(200, pos("POST", CARTS + "/" + id + "/resume", t2, null)).get("cart");
    assertEquals("OPEN", resumed.get("status").asText());
    assertEquals(t2.registerId(), resumed.get("registerId").asLong());
    assertEquals(List.of("P-1:1:10.0000:10.00"), lines(resumed));
    assertCode(409, "CART_OF_ANOTHER_REGISTER", pos("POST", CARTS + "/" + id + "/scans", t,
        "{\"scans\": [{\"code\": \"P-1\"}]}"));
    assertEquals(id, id(ok(200, pos("GET", CARTS + "/" + id, t, null)).get("cart")), "the store's carts are read");
    assertCode(409, "CART_NOT_SUSPENDED", pos("POST", CARTS + "/" + id + "/resume", t, null));

    // its history: created, suspended, resumed
    List<String> actions = new ArrayList<>();
    ok(200, send("GET", PosModule.CARTS_PATH + "/" + id + "/history", null, admin)).get("data")
        .forEach(h -> actions.add(h.get("action").asText()));
    assertTrue(actions.containsAll(List.of("CREATED", "SUSPENDED", "RESUMED")), actions.toString());
  }

  @Test
  void voidingACartWithLinesTakesThePermissionAndAReason() throws Exception {
    Till boss = openTill(supervisor);
    Till t = signIn(boss, cashier);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    scan(t, id, "PLANK-1");
    assertCode(403, "PERMISSION_DENIED", pos("POST", CARTS + "/" + id + "/void", t,
        "{\"reasonCode\": \"MISTAKE\"}"));
    assertEquals(List.of("reasonCode:REQUIRED"), errors(pos("POST", CARTS + "/" + id + "/void", boss, null)));
    assertEquals(List.of("reasonCode:UNKNOWN_REASON_CODE"), errors(pos("POST", CARTS + "/" + id + "/void", boss,
        "{\"reasonCode\": \"DISC\"}")));
    JsonNode voided = ok(200, pos("POST", CARTS + "/" + id + "/void", boss, """
        {"reasonCode": "MISTAKE", "note": "Wrong customer"}""")).get("cart");
    assertEquals("VOIDED", voided.get("status").asText());
    assertEquals("MISTAKE", voided.get("voidReasonCode").asText());
    assertEquals("Wrong customer", voided.get("voidNote").asText());
    assertEquals(boss.employeeId(), voided.get("voidedByEmployeeId").asLong());
    assertFalse(voided.has("lines"), "a finished transaction is a header");
    assertEquals(1, voided.get("lineCount").asInt());
    assertCode(409, "CART_NOT_OPEN", pos("PATCH", CARTS + "/" + id, boss, "{\"version\": %d, \"note\": \"x\"}"
        .formatted(voided.get("version").asLong())));
    assertCode(409, "CART_NOT_OPEN", pos("POST", CARTS + "/" + id + "/void", boss,
        "{\"reasonCode\": \"MISTAKE\"}"));
  }

  @Test
  void closingTheDrawerDropsAnEmptyCart() throws Exception {
    Till t = openTill(supervisor);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    ok(200, pos("POST", DRAWER + "/close", t, close("0.00", "0")));
    assertEquals("VOIDED", row("SELECT status FROM pos_transactions WHERE id = ?", id));
    assertCode(409, "NO_OPEN_SESSION", pos("POST", CARTS, t, "{}"));
  }

  @Test
  void theTillsRefusals() throws Exception {
    Till t = till(supervisor);
    assertCode(409, "NO_OPEN_SESSION", pos("POST", CARTS, t, "{}"));
    // a user's session, even an administrator's, holds no POS permission
    assertCode(403, "PERMISSION_DENIED", send("POST", CARTS, "{}", admin));
    ok(200, pos("POST", DRAWER + "/open", t, null));
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    assertCode(404, "NOT_FOUND", pos("GET", CARTS + "/999999", t, null));
    assertEquals(List.of("scans:REQUIRED"), errors(pos("POST", CARTS + "/" + id + "/scans", t, "{}")));
    assertEquals(List.of("scans[0].quantity:MUST_BE_POSITIVE"), errors(pos("POST", CARTS + "/" + id + "/scans", t,
        "{\"scans\": [{\"code\": \"P-1\", \"quantity\": -1}]}")));
  }

  // ---- the register catalog ----

  @Test
  void theCatalogGivesWhatChangedSinceTheCursor() throws Exception {
    Till t = till(supervisor);
    JsonNode page = ok(200, pos("GET", PosCartController.CATALOG_PATH, t, null));
    assertTrue(page.get("complete").asBoolean());
    JsonNode p1 = find(page.get("products"), plank);
    assertEquals("P-1", p1.get("productNo").asText());
    assertEquals("UN", p1.get("unitCode").asText());
    assertTrue(p1.get("isEnabled").asBoolean());
    assertFalse(find(page.get("products"), disabled).get("isEnabled").asBoolean());
    List<String> barcodes = new ArrayList<>();
    page.get("barcodes").forEach(b -> barcodes.add(b.get("barcode").asText() + "x" + plain(b.get("quantity"))));
    assertTrue(barcodes.containsAll(List.of("PLANK-1x1", "CASE-1x6")), barcodes.toString());
    assertEquals("2.50", money(find(page.get("products"), service).get("unitPrice")));
    JsonNode lumber = find(page.get("categories"), p1.get("productCategoryId").asLong());
    assertEquals("LUMBER", lumber.get("code").asText());
    assertEquals("Lumber", lumber.get("name").asText());
    assertFalse(p1.has("unitAmount") || p1.has("unitCost") || p1.has("currencyId"), p1.toString());

    // a change since: in the next page (rows of the last minute come again; the till keeps the last)
    JsonNode product = ok(200, send("GET", "/masterdata/products/" + service, null, admin));
    ok(200, send("PATCH", "/masterdata/products/" + service, "{\"version\": %d, \"name\": \"Cutting to length\"}"
        .formatted(product.get("version").asLong()), admin));
    JsonNode next = ok(200, pos("GET", PosCartController.CATALOG_PATH + "?cursor=" + page.get("cursor").asText(), t,
        null));
    assertEquals("Cutting to length", find(next.get("products"), service).get("name").asText());
    assertEquals(List.of("cursor:INVALID_VALUE"), errors(pos("GET", PosCartController.CATALOG_PATH
        + "?cursor=nope", t, null)));
    assertEquals(List.of("cursor:INVALID_VALUE"), errors(pos("GET", PosCartController.CATALOG_PATH
        + "?cursor=c2.1.1.1.1.1.-1", t, null)));
  }

  @Test
  void aPriceChangeBringsTheProductInTheNextPage() throws Exception {
    Till t = openTill(supervisor);
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long cad = stack.idOf("currencies", ACME, "CAD");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"HARDWARE\", \"description\": \"Hardware\"}", admin)));
    long nails = product("P-NAILS", "Nails", "NON_INVENTORY", "8.00", true, cad, unit, category);
    long usd = product("P-USD", "Priced in dollars", "NON_INVENTORY", "8.00", true, usd(), unit, category);
    // long ago for the catalog: read to its end, a page repeats the last minute only
    sql("UPDATE products SET updated_at = updated_at - INTERVAL 1 DAY WHERE company_id = ?", ACME);
    sql("UPDATE product_categories SET updated_at = updated_at - INTERVAL 1 DAY WHERE company_id = ?", ACME);
    JsonNode page = ok(200, pos("GET", PosCartController.CATALOG_PATH, t, null));
    assertEquals("8.00", money(find(page.get("products"), nails).get("unitPrice")));
    assertTrue(find(page.get("products"), usd).get("unitPrice").isNull(), "a cart can't price it either");
    String cursor = PosCartController.CATALOG_PATH + "?cursor=" + page.get("cursor").asText();
    // the page's last second is read again, so make the nails alone older than it
    sql("UPDATE products SET updated_at = updated_at - INTERVAL 1 DAY WHERE id = ?", nails);
    assertFalse(ids(ok(200, pos("GET", cursor, t, null)).get("products")).contains(nails));

    JsonNode change = ok(201, send("POST", "/pricing/price-changes", """
        {"effectiveDate": "%s", "lines": [{"productId": %d, "newPrice": "9.25"}]}"""
        .formatted(LocalDate.now(), nails), admin));
    ok(200, send("POST", "/pricing/price-changes/" + id(change) + "/approve", null, admin));
    JsonNode next = ok(200, pos("GET", cursor, t, null));
    assertEquals("9.25", money(find(next.get("products"), nails).get("unitPrice")));
    // what the cart charges
    long cart = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode line = ok(200, pos("POST", CARTS + "/" + cart + "/scans", t, "{\"scans\": [{\"code\": \"P-NAILS\"}]}"))
        .at("/cart/lines/0");
    assertEquals("9.25", money(line.get("unitPrice")));

    // a renamed category comes alone; a deleted product comes without a price
    sql("UPDATE product_categories SET description = 'Fasteners', updated_at = UTC_TIMESTAMP() WHERE id = ?", category);
    sql("UPDATE products SET deleted_at = UTC_TIMESTAMP(), live_key = NULL, updated_at = UTC_TIMESTAMP() WHERE id = ?",
        usd);
    next = ok(200, pos("GET", cursor, t, null));
    assertEquals("Fasteners", find(next.get("categories"), category).get("name").asText());
    JsonNode gone = find(next.get("products"), usd);
    assertTrue(gone.get("isDeleted").asBoolean() && gone.get("unitPrice").isNull(), gone.toString());
    // a cursor from before prices were in the catalog reads everything again
    JsonNode again = ok(200, pos("GET", PosCartController.CATALOG_PATH + "?cursor=c1.4102444800.0.4102444800.0", t,
        null));
    assertTrue(ids(again.get("products")).containsAll(List.of(plank, service, nails)), again.toString());
  }

  // ---- the back office ----

  @Test
  void theBackOfficeReadsTransactions() throws Exception {
    Till t = openTill(supervisor);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    scan(t, id, "PLANK-1");
    JsonNode row = ok(200, send("GET", PosModule.CARTS_PATH + "/" + id, null, admin));
    assertEquals("OPEN", row.get("status").asText());
    assertEquals(t.registerId(), row.get("registerId").asLong());
    JsonNode lines = ok(200, send("QUERY", PosModule.CART_LINES_PATH, """
        {"where": {"field": "transactionId", "op": "equals", "value": %d}}""".formatted(id), admin)).get("data");
    assertEquals(1, lines.size());
    int write = send("PATCH", PosModule.CARTS_PATH + "/" + id, "{\"version\": 0}", admin).statusCode();
    assertTrue(write == 404 || write == 405, "no generic write: " + write);
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String registerCode, String token,
      String employeeNo, long employeeId) {
  }

  /** A till whose drawer is open. */
  private static Till openTill(long posRole) throws Exception {
    Till t = till(posRole);
    ok(200, pos("POST", DRAWER + "/open", t, null));
    return t;
  }

  /** A paired workstation of the store with a register on the till account, and an employee signed in on it. */
  private static Till till(long posRole) throws Exception {
    String code = code();
    JsonNode w = ok(201, send("POST", WorkstationController.PATH, "{\"code\": \"%s\", \"siteId\": %d}"
        .formatted(code, SITE), admin));
    long workstation = id(w);
    String key = ok(200, send("POST", WorkstationController.PATH + "/" + workstation + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "win", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID(), code), admin)).get("deviceKey").asText();
    sql("UPDATE workstations SET cash_drawer = 'RECEIPT_PRINTER' WHERE id = ?", workstation);
    JsonNode register = ok(201, send("POST", PosModule.REGISTERS_PATH, """
        {"code": "%s", "name": "Till", "storeId": %d, "workstationId": %d, "cashAccountId": %d}"""
        .formatted(code, store, workstation, till), admin));
    return signIn(new Till(workstation, key, id(register), code, null, null, 0), posRole);
  }

  /** Another employee with this POS role signed in on the same workstation. */
  private static Till signIn(Till t, long posRole) throws Exception {
    String employeeNo = "E" + code();
    long employee = id(ok(201, send("POST", StaffModule.EMPLOYEES_PATH, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %d}"""
        .formatted(employeeNo, employeeNo, SITE, posRole), admin)));
    ok(200, send("POST", StaffModule.EMPLOYEES_PATH + "/" + employee + "/pin", "{\"pin\": \"" + PIN + "\"}", admin));
    String account = stack.login("STORE", PASSWORD);
    String token = ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "%s", "pin": "%s"}""".formatted(employeeNo, PIN), account, ACME,
        Map.of(DeviceKeys.HEADER, t.key()))).get("token").asText();
    return new Till(t.workstationId(), t.key(), t.registerId(), t.registerCode(), token, employeeNo, employee);
  }

  private static long product(String productNo, String name, String type, String price, boolean enabled, long cad,
      long unit, long category) throws Exception {
    long id = id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "%s", "name": "%s", "type": "%s", "unitAmount": "%s", "currencyId": %d, "unitOfMeasureId": %d,
         "productCategoryId": %d, "isEnabled": %s}""".formatted(productNo, name, type, price, cad, unit, category,
        enabled), admin)));
    PRODUCT_NOS.put(id, productNo);
    return id;
  }

  /** Stock at the yard, from a posted opening journal. */
  private static void opening(long product, String quantity) throws Exception {
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [{"lineType": "OPENING", "productId": %d,
         "locationId": %d, "quantity": "%s", "unitCost": "4.00"}]}""".formatted(LocalDate.now(), product, YARD,
        quantity), admin)));
    ok(200, send("POST", "/inventory/journals/" + journal + "/post", null, admin));
  }

  private static void scan(Till t, long cart, String code) throws Exception {
    JsonNode r = ok(200, pos("POST", CARTS + "/" + cart + "/scans", t, "{\"scans\": [{\"code\": \"%s\"}]}"
        .formatted(code)));
    assertTrue(r.get("rejected").isEmpty(), r.toString());
  }

  /** Each line as "productNo:quantity:unitPrice:lineAmount". */
  private static List<String> lines(JsonNode cart) {
    List<String> out = new ArrayList<>();
    cart.get("lines").forEach(l -> out.add(PRODUCT_NOS.get(l.get("productId").asLong()) + ":"
        + plain(l.get("quantity")) + ":" + new BigDecimal(l.get("unitPrice").asText()).setScale(4) + ":"
        + money(l.get("lineAmount"))));
    return out;
  }

  private static String plain(JsonNode n) {
    return new BigDecimal(n.asText()).stripTrailingZeros().toPlainString();
  }

  private static String money(JsonNode n) {
    return new BigDecimal(n.asText()).setScale(2).toPlainString();
  }

  private static long usd() throws Exception {
    return id(ok(201, send("POST", "/masterdata/currencies", """
        {"code": "USD", "name": "US dollar"}""", admin)));
  }

  private static List<Long> ids(JsonNode list) {
    List<Long> out = new ArrayList<>();
    list.forEach(n -> out.add(n.get("id").asLong()));
    return out;
  }

  private static JsonNode find(JsonNode list, long id) {
    for (JsonNode n : list) {
      if (n.get("id").asLong() == id) {
        return n;
      }
    }
    throw new AssertionError(id + " not in " + list);
  }

  /** Every counted tender at 0 but cash. */
  private static String close(String cashCounted, String closingFloat) {
    return """
        {"counts": [{"tenderTypeId": %d, "amount": "%s"}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": 0}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": 0}], "closingFloat": "%s"}""".formatted(cash, cashCounted, debit,
        visa, mc, cheque, closingFloat);
  }

  private static String code() {
    return "C" + (++codes);
  }

  private static HttpResponse<String> pos(String method, String path, Till t, String body) throws Exception {
    return pos(method, path, t, body, null);
  }

  private static HttpResponse<String> pos(String method, String path, Till t, String body, String idempotencyKey)
      throws Exception {
    Map<String, String> headers = new HashMap<>();
    headers.put(DeviceKeys.HEADER, t.key());
    if (idempotencyKey != null) {
      headers.put(IdempotencyKey.HEADER, idempotencyKey);
    }
    return stack.send(method, path, body, t.token(), ACME, headers);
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

  private static HttpResponse<String> assertStatus(int status, HttpResponse<String> r) {
    assertEquals(status, r.statusCode(), r.body());
    return r;
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static void assertCode(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), code + ": " + r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
  }

  private static List<String> problems(JsonNode list) {
    List<String> out = new ArrayList<>();
    list.forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out.stream().sorted().toList();
  }

  /** A 422's errors as "field:CODE", sorted. */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    return problems(MySqlTestStack.json(r).get("errors"));
  }
}
