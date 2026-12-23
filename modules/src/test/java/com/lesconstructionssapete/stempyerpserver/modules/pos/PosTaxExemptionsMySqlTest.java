package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesModule;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffModule;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;

/**
 * Tax exemptions at the till (docs/ARCHITECTURE.md §19.7, §33.15 step 8b)
 * against MySQL: a cart taking its customer's status card, the taxes it
 * takes off, the invoice and the receipt that keep it, the X report's
 * count; a walk-in's exemption with its number and holder, given by a
 * cashier with no special permission; clearing one; the refusals; a return
 * without a receipt taxed with the cart's exemption. 4 planks at 10.00 are
 * 45.99 taxed in Quebec, 40.00 exempt.
 */
class PosTaxExemptionsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the store's account. */
  private static final long U1 = 2, U2 = 3;
  private static final long SITE = 10, YARD = 1;
  private static final String CARTS = PosCartController.CARTS_PATH;
  private static final String DRAWER = PosDrawerController.DRAWER_PATH;
  private static final String CARD = "1234567890";

  private static MySqlTestStack stack;
  private static String admin;
  private static long store, walkIn, supervisor, cashierRole, cad;
  private static long till, receivables;
  private static long cash, account, cheque;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosTaxExemptionsMySqlTest.class, AuthSettings.defaults(), PosTaxExemptionsMySqlTest::seed);
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = stack.idOf("gl_accounts", "account_no", ACME, "1015");
    receivables = stack.idOf("gl_accounts", "account_no", ACME, "1200");
    cash = stack.idOf("tender_types", ACME, "CASH");
    account = stack.idOf("tender_types", ACME, "ACCOUNT");
    cheque = stack.idOf("tender_types", ACME, "CHEQUE");
    ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"MISTAKE\", \"name\": \"Mistake\", \"kind\": \"VOID\"}",
        admin));
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cashierRole = stack.idOf("pos_roles", ACME, "CASHIER");
    cad = stack.idOf("currencies", ACME, "CAD");
    walkIn = customer("Walk-in", "");
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    long plank = id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-1", "name": "2x6x12", "type": "INVENTORY", "unitAmount": "10.00", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}""".formatted(cad, unit, category),
        admin)));
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "1000", "unitCost": "4.00"}]}"""
        .formatted(LocalDate.now(), plank, YARD), admin)));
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

  // ---- tests ----

  @Test
  void aCustomersCardMakesTheSaleTaxFree() throws Exception {
    long status = customer("Status card", ", \"taxExemptionCode\": \"FIRST_NATIONS\", \"taxExemptionNumber\": \""
        + CARD + "\"");
    Till t = openTill(cashierRole);
    long id = cart(t, status, "4");
    JsonNode cart = ok(200, pos("GET", CARTS + "/" + id, t, null)).get("cart");
    assertEquals("FIRST_NATIONS", cart.get("taxExemptionCode").asText());
    assertEquals(CARD, cart.get("taxExemptionNumber").asText());
    assertEquals("0.00", money(cart.get("taxTotal")));
    assertEquals("40.00", money(cart.get("total")));

    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "40.00")));
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    JsonNode invoice = ok(200, send("GET", "/sales/posted-invoices/" + done.get("invoiceId").asLong(), null, admin));
    assertEquals("FIRST_NATIONS", invoice.get("taxExemptionCode").asText());
    assertEquals(CARD, invoice.get("taxExemptionNumber").asText());
    assertEquals("0.00", money(invoice.get("taxTotal")));
    assertEquals("40.00", money(invoice.get("total")));

    JsonNode printed = ok(200, pos("POST", CARTS + "/" + id + "/receipts", t, "{\"language\": \"en\"}"));
    assertEquals(CARD, printed.get("receipt").get("taxExemption").get("number").asText());
    String plain = printed.get("layout").get("plain").asText();
    // the test company's types are named in its language, French
    for (String expected : List.of("Tax exempt: Premières Nations", "  No. " + CARD)) {
      assertTrue(plain.contains(expected), expected + " in\n" + plain);
    }
    assertTrue(!plain.contains("GST") && !plain.contains("QST"), plain);

    Till sup = signIn(t, supervisor);
    JsonNode exempt = ok(200, pos("GET", DRAWER + "/x-report", sup, null)).get("sales").get("taxExempt");
    assertEquals(1, exempt.get("transactions").asInt());
    assertEquals("40.00", money(exempt.get("total")));

    // a post-void gives back what was charged: no taxes, its credit note with the invoice's exemption
    long pv = id(ok(201, pos("POST", PosReturnController.RECEIPTS_PATH + "/" + id + "/post-void", sup,
        "{\"reasonCode\": \"ERROR\"}")).get("cart"));
    JsonNode voiding = ok(200, pos("GET", CARTS + "/" + pv, sup, null)).get("cart");
    assertEquals("-40.00", money(voiding.get("total")));
    ok(200, pos("POST", CARTS + "/" + pv + "/payments", sup, pay(cash, "40.00")));
    ok(200, pos("POST", CARTS + "/" + pv + "/complete", sup, "{}"));
    JsonNode credit = ok(200, send("QUERY", SalesModule.POSTED_INVOICES_PATH, """
        {"where": {"field": "creditedInvoiceId", "op": "equals", "value": %d}}"""
        .formatted(done.get("invoiceId").asLong()), admin)).get("data").get(0);
    assertEquals("FIRST_NATIONS", credit.get("taxExemptionCode").asText());
    assertEquals("0.00", money(credit.get("taxTotal")));
  }

  @Test
  void aWalkInsExemptionKeepsWhoseCardItIs() throws Exception {
    Till t = openTill(cashierRole); // a plain cashier: no permission asked
    long id = cart(t, null, "4");
    long version = ok(200, pos("GET", CARTS + "/" + id, t, null)).get("cart").get("version").asLong();
    assertEquals(List.of("taxExemptionHolder:REQUIRED", "taxExemptionNumber:REQUIRED"), errors(pos("PATCH",
        CARTS + "/" + id, t, "{\"version\": %d, \"taxExemptionCode\": \"FIRST_NATIONS\"}".formatted(version))));
    JsonNode cart = ok(200, pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "taxExemptionCode": "FIRST_NATIONS", "taxExemptionNumber": "555",
         "taxExemptionHolder": "J. Tremblay"}""".formatted(version))).get("cart");
    assertEquals("40.00", money(cart.get("total")));

    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "40.00")));
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    JsonNode invoice = ok(200, send("GET", "/sales/posted-invoices/" + done.get("invoiceId").asLong(), null, admin));
    assertEquals(walkIn, invoice.get("customerId").asLong());
    assertEquals("J. Tremblay", invoice.get("taxExemptionHolder").asText());
    assertEquals("555", invoice.get("taxExemptionNumber").asText());
    String plain = ok(200, pos("POST", CARTS + "/" + id + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    assertTrue(plain.contains("Holder: J. Tremblay"), plain);

    // an export: no number, the holder still
    long export = cart(t, null, "1");
    long v = ok(200, pos("GET", CARTS + "/" + export, t, null)).get("cart").get("version").asLong();
    assertEquals("10.00", money(ok(200, pos("PATCH", CARTS + "/" + export, t, """
        {"version": %d, "taxExemptionCode": "EXPORT", "taxExemptionHolder": "Vermont Lumber Co."}"""
        .formatted(v))).get("cart").get("total")));
  }

  @Test
  void anExemptionMayBeClearedAndIsRefusedWhereItHasNoPlace() throws Exception {
    long status = customer("Card holder", ", \"taxExemptionCode\": \"FIRST_NATIONS\", \"taxExemptionNumber\": \""
        + CARD + "\"");
    long expired = customer("Expired", ", \"taxExemptionCode\": \"FIRST_NATIONS\", \"taxExemptionNumber\": \"9\", "
        + "\"taxExemptionExpires\": \"" + LocalDate.now().minusDays(1) + "\"");
    Till t = openTill(cashierRole);

    long id = cart(t, status, "4");
    long version = ok(200, pos("GET", CARTS + "/" + id, t, null)).get("cart").get("version").asLong();
    JsonNode cleared = ok(200, pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "taxExemptionCode": null, "taxExemptionNumber": null}""".formatted(version)))
        .get("cart");
    assertTrue(cleared.get("taxExemptionCode").isNull(), cleared.toString());
    assertEquals("45.99", money(cleared.get("total")));
    assertEquals(List.of("taxExemptionCode:UNKNOWN_TAX_EXEMPTION"), errors(pos("PATCH", CARTS + "/" + id, t,
        "{\"version\": %d, \"taxExemptionCode\": \"NOPE\"}".formatted(cleared.get("version").asLong()))));

    // an expired card is not taken
    Till next = openTill(cashierRole);
    long late = cart(next, expired, "4");
    JsonNode lateCart = ok(200, pos("GET", CARTS + "/" + late, next, null)).get("cart");
    assertTrue(lateCart.get("taxExemptionCode").isNull(), lateCart.toString());
    assertEquals("45.99", money(lateCart.get("total")));

    // a payment on account has no taxes
    Till other = openTill(cashierRole);
    assertEquals(List.of("taxExemptionCode:NO_TAX_TO_EXEMPT"), errors(pos("POST", CARTS, other, """
        {"customerId": %d, "accountPayment": "10.00", "taxExemptionCode": "EXPORT",
         "taxExemptionHolder": "x"}""".formatted(status))));
  }

  @Test
  void aReturnWithoutAReceiptIsCreditedWithTheCartsExemption() throws Exception {
    long desk = id(ok(201, send("POST", StaffModule.POS_ROLES_PATH, """
        {"code": "NORECEIPT", "name": "No receipt desk",
         "permissions": ["pos.sale.make", "pos.return.noReceipt"]}""", admin)));
    Till t = openTill(desk);
    long id = id(ok(201, pos("POST", CARTS, t, """
        {"taxExemptionCode": "FIRST_NATIONS", "taxExemptionNumber": "777", "taxExemptionHolder": "M. Bastien"}"""))
        .get("cart"));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + id + "/returns", t,
        "{\"lines\": [{\"code\": \"P-1\", \"quantity\": 1}]}")).get("cart");
    assertEquals("0.00", money(cart.get("lines").get(0).get("taxAmount")));
    assertEquals("-10.00", money(cart.get("total")));
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "10.00")));
    ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}"));
    JsonNode credit = ok(200, send("QUERY", SalesModule.POSTED_INVOICES_PATH, """
        {"where": {"field": "taxExemptionNumber", "op": "equals", "value": "777"}}""", admin)).get("data").get(0);
    assertEquals("CREDIT_NOTE", credit.get("kind").asText());
    assertEquals("FIRST_NATIONS", credit.get("taxExemptionCode").asText());
    assertEquals("M. Bastien", credit.get("taxExemptionHolder").asText());
    assertEquals("0.00", money(credit.get("taxTotal")));
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String token, long employeeId,
      String employeeNo) {
  }

  private static long returnsRoleId;

  /** A POS role that sells and takes returns, nothing more. */
  private static synchronized long returnsRole() throws Exception {
    if (returnsRoleId == 0) {
      returnsRoleId = id(ok(201, send("POST", StaffModule.POS_ROLES_PATH, """
          {"code": "RETURNS", "name": "Returns desk", "permissions": ["pos.sale.make", "pos.return.make"]}""",
          admin)));
    }
    return returnsRoleId;
  }

  private static long customer(String name, String more) throws Exception {
    return id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "%s", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"%s}"""
        .formatted(name, cad, more), admin)));
  }

  /** A cart of planks, to the customer (null: the walk-in). */
  private static long cart(Till t, Long customerId, String quantity) throws Exception {
    long id = id(ok(201, pos("POST", CARTS, t, customerId == null ? "{}"
        : "{\"customerId\": " + customerId + "}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + id + "/scans", t, """
        {"scans": [{"code": "P-1", "quantity": "%s"}]}""".formatted(quantity)));
    return id;
  }

  private static String onAccount(String amount, String reference) {
    return reference == null ? pay(account, amount)
        : "{\"tenderTypeId\": %d, \"amount\": \"%s\", \"reference\": \"%s\"}".formatted(account, amount, reference);
  }

  private static String pay(long tender, String amount) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\"}".formatted(tender, amount);
  }

  /** The customer's ledger entries as "TYPE:amount:open", in order. */
  private static List<String> ledger(long customerId) throws Exception {
    List<String> out = new ArrayList<>();
    ok(200, send("QUERY", SalesModule.LEDGER_PATH, """
        {"where": {"field": "customerId", "op": "equals", "value": %d}, "sort": [{"field": "id"}]}"""
        .formatted(customerId), admin)).get("data").forEach(e -> out.add(e.get("entryType").asText() + ":"
            + money(e.get("amount")) + ":" + money(e.get("openAmount"))));
    return out;
  }

  /** A paired workstation of the store with a register, its drawer opened by an employee of this POS role. */
  private static Till openTill(long posRole) throws Exception {
    String code = "C" + (++codes);
    JsonNode w = ok(201, send("POST", WorkstationController.PATH, "{\"code\": \"%s\", \"siteId\": %d}"
        .formatted(code, SITE), admin));
    long workstation = id(w);
    String key = ok(200, send("POST", WorkstationController.PATH + "/" + workstation + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "mac", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID(), code), admin)).get("deviceKey").asText();
    long register = id(ok(201, send("POST", PosModule.REGISTERS_PATH, """
        {"code": "%s", "name": "Till", "storeId": %d, "workstationId": %d, "cashAccountId": %d}"""
        .formatted(code, store, workstation, till), admin)));
    Till t = signIn(new Till(workstation, key, register, null, 0, null), supervisor);
    ok(200, pos("POST", DRAWER + "/open", t, null));
    return posRole == supervisor ? t : signIn(t, posRole);
  }

  /** Another employee of this POS role signed in on the same workstation. */
  private static Till signIn(Till t, long posRole) throws Exception {
    String employeeNo = "E" + (++codes);
    long employee = id(ok(201, send("POST", StaffModule.EMPLOYEES_PATH, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %d}"""
        .formatted(employeeNo, employeeNo, SITE, posRole), admin)));
    ok(200, send("POST", StaffModule.EMPLOYEES_PATH + "/" + employee + "/pin", "{\"pin\": \"" + PIN + "\"}", admin));
    String storeAccount = stack.login("STORE", PASSWORD);
    String token = ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "%s", "pin": "%s"}""".formatted(employeeNo, PIN), storeAccount, ACME,
        Map.of(DeviceKeys.HEADER, t.key()))).get("token").asText();
    return new Till(t.workstationId(), t.key(), t.registerId(), token, employee, employeeNo);
  }

  private static String withApproval(String body, String employeeNo) {
    return body.substring(0, body.lastIndexOf('}')) + ", \"approval\": {\"employeeNo\": \"" + employeeNo
        + "\", \"pin\": \"" + PIN + "\"}}";
  }

  /** The entry's debits and credits by account. */
  private static void assertEntry(long entryId, Map<Long, String> debits, Map<Long, String> credits)
      throws Exception {
    JsonNode entry = ok(200, send("GET", "/gl/journal-entries/" + entryId, null, admin));
    Map<Long, BigDecimal> d = new HashMap<>(), c = new HashMap<>();
    entry.get("lines").forEach(l -> {
      long a = l.get("accountId").asLong();
      BigDecimal debit = new BigDecimal(l.get("debit").asText());
      BigDecimal credit = new BigDecimal(l.get("credit").asText());
      if (debit.signum() != 0) {
        d.merge(a, debit, BigDecimal::add);
      }
      if (credit.signum() != 0) {
        c.merge(a, credit, BigDecimal::add);
      }
    });
    Map<Long, String> ds = new HashMap<>(), cs = new HashMap<>();
    d.forEach((k, v) -> ds.put(k, v.setScale(2).toPlainString()));
    c.forEach((k, v) -> cs.put(k, v.setScale(2).toPlainString()));
    assertEquals(debits, ds, entry.toString());
    assertEquals(credits, cs, entry.toString());
  }

  private static String money(JsonNode n) {
    return new BigDecimal(n.asText()).setScale(2).toPlainString();
  }

  private static String decimal(Object v) {
    return new BigDecimal(v.toString()).setScale(2).toPlainString();
  }

  private static HttpResponse<String> pos(String method, String path, Till t, String body) throws Exception {
    return stack.send(method, path, body, t.token(), ACME, Map.of(DeviceKeys.HEADER, t.key()));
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
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":"
        + e.get("code").asText()));
    return out.stream().sorted().toList();
  }
}
