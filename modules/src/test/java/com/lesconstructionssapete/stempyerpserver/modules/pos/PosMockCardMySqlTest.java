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
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffModule;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.config.Settings;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;

/**
 * Cards with pos.cardTerminal=MOCK (docs/ARCHITECTURE.md §33.5) against
 * MySQL: the till sends the amount alone, the payment is pending until the
 * terminal answers, and what the till may do meanwhile. The wait is skipped
 * by moving back when a payment was sent (sent).
 */
class PosMockCardMySqlTest {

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
  private static long store, walkIn, supervisor;
  private static long till, cards, receivables;
  private static long debit, visa, cheque;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosMockCardMySqlTest.class, AuthSettings.defaults(), PosMockCardMySqlTest::seed,
        List.of(), Settings.of(Map.of(CardTerminalMode.KEY, "MOCK")));
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = account("1015");
    cards = account("1030");
    receivables = account("1200");
    debit = stack.idOf("tender_types", ACME, "DEBIT");
    visa = stack.idOf("tender_types", ACME, "VISA");
    cheque = stack.idOf("tender_types", ACME, "CHEQUE");
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    long cad = stack.idOf("currencies", ACME, "CAD");
    walkIn = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Walk-in", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"}"""
        .formatted(cad), admin)));
    // the store's entries carry its STORE dimension
    long dimension = id(ok(201, send("POST", "/gl/dimensions", "{\"code\": \"STORE\", \"name\": \"Stores\"}",
        admin)));
    long mill = id(ok(201, send("POST", "/gl/dimension-values", """
        {"dimensionId": %d, "code": "MILL", "name": "Sawmill"}""".formatted(dimension), admin)));
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d,
         "glDimensionValueId": %d}""".formatted(SITE, walkIn, mill), admin)));
    ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"MISTAKE\", \"name\": \"Mistake\", \"kind\": \"VOID\"}",
        admin));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    long plank = product("P-1", "2x6x12", "INVENTORY", "10.00", cad, unit, category);
    product("P-2", "Cutting", "SERVICE", "2.50", cad, unit, category);
    ok(201, send("POST", "/masterdata/product-barcodes", "{\"productId\": %d, \"barcode\": \"PLANK-1\"}"
        .formatted(plank), admin));
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [{"lineType": "OPENING", "productId": %d,
         "locationId": %d, "quantity": "100", "unitCost": "4.00"}]}""".formatted(LocalDate.now(), plank, YARD),
        admin)));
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

  @Test
  void aCardIsPendingUntilTheTerminalApprovesIt() throws Exception {
    Till t = openTill();
    assertEquals("MOCK", ok(200, pos("GET", PosTillSetupController.SETUP_PATH, t, null)).at("/settings/cardTerminal")
        .asText());
    long id = cart(t);
    String payments = CARTS + "/" + id + "/payments";

    // the terminal's to give, not the till's; the amount is checked as ever
    assertEquals(List.of("cardLast4:NOT_APPLICABLE", "reference:NOT_APPLICABLE"), errors(pos("POST", payments, t,
        card(visa, "5", "4242"))));
    assertEquals(List.of("amount:CHANGE_NOT_ALLOWED"), errors(pos("POST", payments, t, pay(visa, "20"))));

    // sent: nothing is paid yet, and a retry sends nothing more
    String key = UUID.randomUUID().toString();
    JsonNode sent = ok(200, pos("POST", payments, t, pay(visa, "5.00"), key)).get("checkout");
    JsonNode pending = sent.get("payments").get(0);
    assertEquals("PENDING", pending.get("status").asText());
    assertTrue(pending.get("reference").isNull() && pending.get("cardLast4").isNull(), pending.toString());
    assertEquals("11.50", money(sent.get("balance")));
    assertEquals(1, ok(200, pos("POST", payments, t, pay(visa, "5.00"), key)).at("/checkout/payments").size());

    // meanwhile the cart takes nothing, changes nothing, and is found again by a till that restarts
    assertCode(409, "PAYMENT_PENDING", pos("POST", payments, t, pay(cheque, "3", "101", "BNC")));
    assertCode(409, "PAYMENT_PENDING", pos("POST", CARTS + "/" + id + "/complete", t, "{}"));
    assertCode(409, "PAYMENT_PENDING", pos("POST", CARTS + "/" + id + "/suspend", t, "{}"));
    assertCode(409, "PAYMENT_NOT_APPROVED", pos("POST", payments + "/" + id(pending) + "/void", t, null));
    assertEquals("PENDING", ok(200, pos("GET", CARTS + "/current", t, null))
        .at("/checkout/payments/0/status").asText());
    assertEquals("PENDING", status(t, id, id(pending)));
    assertCode(404, "NOT_FOUND", pos("GET", payments + "/999999", t, null));

    // answered: approved once, with the terminal's code
    answered(id(pending));
    JsonNode approved = ok(200, pos("GET", payments + "/" + id(pending), t, null)).get("checkout");
    assertMock("5.00", approved.get("payments").get(0));
    assertEquals("6.50", money(approved.get("balance")));
    assertEquals(approved, ok(200, pos("GET", payments + "/" + id(pending), t, null)).get("checkout"));
    assertCode(409, "PAYMENT_NOT_PENDING", pos("POST", payments + "/" + id(pending) + "/cancel", t, null));

    // voided, then all of it on another card; completing asks the terminal itself
    assertEquals("VOIDED", ok(200, pos("POST", payments + "/" + id(pending) + "/void", t, null))
        .at("/checkout/payments/0/status").asText());
    answered(send(t, id, debit, "11.50"));
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}"));
    assertMock("11.50", done.at("/checkout/payments/1"));
    assertEntry(done.at("/cart/journalEntryId").asLong(), Map.of(cards, "11.50"), Map.of(receivables, "11.50"));
    JsonNode receipt = ok(200, pos("POST", CARTS + "/" + id + "/receipts", t, "{\"language\": \"en\"}"))
        .get("receipt");
    assertTrue(receipt.at("/tenders/0/detail").asText().contains(MockCardTerminal.CARD_LAST4), receipt.toString());

    // its refund goes through the terminal too
    long line = ((Number) row("SELECT l.id FROM posted_sales_invoice_lines l"
        + " JOIN pos_transactions t ON t.invoice_id = l.invoice_id WHERE l.line_no = 1 AND t.id = ?", id)).longValue();
    long back = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + back + "/returns", t, "{\"lines\": [{\"lineId\": %d, \"quantity\": 1}]}"
        .formatted(line)));
    long refund = send(t, back, debit, "11.50");
    assertCode(409, "PAYMENT_PENDING", pos("POST", CARTS + "/" + back + "/complete", t, "{}"));
    answered(refund);
    JsonNode refunded = ok(200, pos("GET", CARTS + "/" + back + "/payments/" + refund, t, null)).get("checkout");
    assertTrue(refunded.get("settled").asBoolean(), refunded.toString());
    assertMock("-11.50", refunded.get("payments").get(0));
    ok(200, pos("POST", CARTS + "/" + back + "/complete", t, "{}"));
  }

  @Test
  void aCardIsCancelledDeclinedTimedOutOrNotVoidable() throws Exception {
    Till t = openTill();
    long id = cart(t);
    String payments = CARTS + "/" + id + "/payments";

    long cancelled = send(t, id, visa, "11.50");
    assertEquals("CANCELLED", ok(200, pos("POST", payments + "/" + cancelled + "/cancel", t, null))
        .at("/checkout/payments/0/status").asText());
    answered(cancelled);
    assertEquals("CANCELLED", status(t, id, cancelled), "a late answer changes nothing");

    long declined = send(t, id, visa, "1.01");
    answered(declined);
    JsonNode refused = ok(200, pos("GET", payments + "/" + declined, t, null)).get("checkout");
    assertEquals("DECLINED", refused.at("/payments/1/status").asText());
    assertEquals("Insufficient funds", refused.at("/payments/1/terminalMessage").asText());
    assertEquals("11.50", money(refused.get("balance")));

    long silent = send(t, id, visa, "1.02");
    sent(silent, 10);
    assertEquals("PENDING", status(t, id, silent));
    sent(silent, 60);
    assertEquals("TIMED_OUT", status(t, id, silent));

    // none of them holds the cart: it still changes
    long version = ok(200, pos("GET", CARTS + "/" + id, t, null)).at("/cart/version").asLong();
    ok(200, pos("PATCH", CARTS + "/" + id, t, "{\"version\": %d, \"note\": \"Slow\"}".formatted(version)));

    // a void the terminal refuses leaves the payment approved
    long kept = send(t, id, visa, "1.03");
    answered(kept);
    assertEquals("APPROVED", status(t, id, kept));
    assertCode(409, "VOID_REFUSED", pos("POST", payments + "/" + kept + "/void", t, null));
    assertEquals("APPROVED", status(t, id, kept));
    assertCode(409, "BALANCE_DUE", pos("POST", CARTS + "/" + id + "/complete", t, "{}"));
  }

  /** A new cart of one plank: 11.50. */
  private static long cart(Till t) throws Exception {
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + id + "/scans", t, "{\"scans\": [{\"code\": \"PLANK-1\"}]}"));
    return id;
  }

  /** Sends a card payment to the terminal; its id. */
  private static long send(Till t, long cart, long tender, String amount) throws Exception {
    JsonNode payments = ok(200, pos("POST", CARTS + "/" + cart + "/payments", t, pay(tender, amount)))
        .at("/checkout/payments");
    JsonNode last = payments.get(payments.size() - 1);
    assertEquals("PENDING", last.get("status").asText());
    return id(last);
  }

  private static String status(Till t, long cart, long payment) throws Exception {
    for (JsonNode p : ok(200, pos("GET", CARTS + "/" + cart + "/payments/" + payment, t, null))
        .at("/checkout/payments")) {
      if (id(p) == payment) {
        return p.get("status").asText();
      }
    }
    throw new AssertionError("payment " + payment + " isn't in its cart's answer");
  }

  /** As if the payment had been sent long enough ago for the terminal to answer. */
  private static void answered(long payment) throws SQLException {
    sent(payment, 10);
  }

  private static void sent(long payment, int secondsAgo) throws SQLException {
    sql("UPDATE pos_cart_lines SET created_at = UTC_TIMESTAMP() - INTERVAL ? SECOND WHERE id = ?", secondsAgo, payment);
  }

  private static String pay(long tender, String amount, String reference, String bank) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\", \"reference\": \"%s\", \"bank\": \"%s\"}"
        .formatted(tender, amount, reference, bank);
  }

  private static void assertMock(String amount, JsonNode payment) {
    assertEquals(amount, money(payment.get("amount")));
    assertEquals("APPROVED", payment.get("status").asText());
    assertTrue(payment.get("reference").asText().matches("MOCK-[0-9]{6}"), payment.toString());
    assertEquals("0000", payment.get("cardLast4").asText());
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String token, long employeeId) {
  }

  /** A paired workstation of the store with a register on the till account, its drawer open. */
  private static Till openTill() throws Exception {
    String code = "C" + (++codes);
    JsonNode w = ok(201, send("POST", WorkstationController.PATH, "{\"code\": \"%s\", \"siteId\": %d}"
        .formatted(code, SITE), admin));
    long workstation = id(w);
    String key = ok(200, send("POST", WorkstationController.PATH + "/" + workstation + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "win", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID(), code), admin)).get("deviceKey").asText();
    sql("UPDATE workstations SET cash_drawer = 'RECEIPT_PRINTER' WHERE id = ?", workstation);
    long register = id(ok(201, send("POST", PosModule.REGISTERS_PATH, """
        {"code": "%s", "name": "Till", "storeId": %d, "workstationId": %d, "cashAccountId": %d}"""
        .formatted(code, store, workstation, till), admin)));
    String employeeNo = "E" + code;
    long employee = id(ok(201, send("POST", StaffModule.EMPLOYEES_PATH, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %d}"""
        .formatted(employeeNo, employeeNo, SITE, supervisor), admin)));
    ok(200, send("POST", StaffModule.EMPLOYEES_PATH + "/" + employee + "/pin", "{\"pin\": \"" + PIN + "\"}", admin));
    String account = stack.login("STORE", PASSWORD);
    String token = ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "%s", "pin": "%s"}""".formatted(employeeNo, PIN), account, ACME,
        Map.of(DeviceKeys.HEADER, key))).get("token").asText();
    Till t = new Till(workstation, key, register, token, employee);
    ok(200, pos("POST", DRAWER + "/open", t, null));
    return t;
  }

  private static long product(String productNo, String name, String type, String price, long cad, long unit,
      long category) throws Exception {
    return id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "%s", "name": "%s", "type": "%s", "unitAmount": "%s", "currencyId": %d, "unitOfMeasureId": %d,
         "productCategoryId": %d, "isEnabled": true}""".formatted(productNo, name, type, price, cad, unit,
        category), admin)));
  }

  private static long account(String accountNo) {
    return stack.idOf("gl_accounts", "account_no", ACME, accountNo);
  }

  private static String pay(long tender, String amount) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\"}".formatted(tender, amount);
  }

  private static String card(long tender, String amount, String last4) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\", \"reference\": \"A1\", \"cardLast4\": \"%s\"}"
        .formatted(tender, amount, last4);
  }

  /** The entry's debits and credits by account; returns it. */
  private static JsonNode assertEntry(long entryId, Map<Long, String> debits, Map<Long, String> credits)
      throws Exception {
    JsonNode entry = ok(200, send("GET", "/gl/journal-entries/" + entryId, null, admin));
    Map<Long, String> d = new HashMap<>(), c = new HashMap<>();
    entry.get("lines").forEach(l -> {
      long account = l.get("accountId").asLong();
      BigDecimal debit = new BigDecimal(l.get("debit").asText());
      BigDecimal credit = new BigDecimal(l.get("credit").asText());
      if (debit.signum() != 0) {
        d.merge(account, debit.setScale(2).toPlainString(), (a, b) -> new BigDecimal(a).add(new BigDecimal(b))
            .toPlainString());
      }
      if (credit.signum() != 0) {
        c.merge(account, credit.setScale(2).toPlainString(), (a, b) -> new BigDecimal(a).add(new BigDecimal(b))
            .toPlainString());
      }
    });
    assertEquals(debits, d, entry.toString());
    assertEquals(credits, c, entry.toString());
    return entry;
  }

  private static String money(JsonNode n) {
    return new BigDecimal(n.asText()).setScale(2).toPlainString();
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
