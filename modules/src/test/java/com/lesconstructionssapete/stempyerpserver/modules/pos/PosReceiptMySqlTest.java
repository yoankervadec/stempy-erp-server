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
 * Receipts and the electronic journal (docs/ARCHITECTURE.md §33.14,
 * §33.15 step 4e) against MySQL: the original once, copies only with the
 * permission and marked, gift receipts without prices, the language and the
 * printer's width, the back office's preview, the prints in the history,
 * and the journal's searches and pages.
 */
class PosReceiptMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the store's account. */
  private static final long U1 = 2, U2 = 3;
  private static final long SITE = 10, YARD = 1;
  private static final String CARTS = PosCartController.CARTS_PATH;
  private static final String DRAWER = PosDrawerController.DRAWER_PATH;
  private static final String JOURNAL = PosReceiptController.JOURNAL_PATH;

  private static MySqlTestStack stack;
  private static String admin;
  private static long store, supervisor, cashier, till, cash;
  private static long plank;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosReceiptMySqlTest.class, AuthSettings.defaults(), PosReceiptMySqlTest::seed);
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = stack.idOf("gl_accounts", "account_no", ACME, "1015");
    cash = stack.idOf("tender_types", ACME, "CASH");
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cashier = stack.idOf("pos_roles", ACME, "CASHIER");
    long cad = stack.idOf("currencies", ACME, "CAD");
    // the company as its receipts name it
    long version = ok(200, send("GET", "/company/companies/" + ACME, null, admin)).get("version").asLong();
    ok(200, send("PATCH", "/company/companies/" + ACME, """
        {"version": %d, "legalName": "Scierie Acme inc.", "phone": "418 555-0101", "gstNumber": "123456789RT0001",
         "qstNumber": "1234567890TQ0001"}""".formatted(version), admin));
    long walkIn = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Walk-in", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"}"""
        .formatted(cad), admin)));
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d,
         "receiptHeaderFr": "Bienvenue au comptoir", "receiptFooterFr": "Merci!", "receiptFooterEn": "Thank you!"}"""
        .formatted(SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"MISTAKE\", \"name\": \"Mistake\", \"kind\": \"VOID\"}",
        admin));
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    plank = id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-1", "name": "2x6x12", "type": "INVENTORY", "unitAmount": "10.00", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}""".formatted(cad, unit, category),
        admin)));
    ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-2", "name": "Cutting", "type": "SERVICE", "unitAmount": "2.50", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}""".formatted(cad, unit, category),
        admin));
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
                           address_line1, city, province_code, postal_code, country_code, is_enabled, created_at,
                           updated_at) VALUES
          (10, 2, 'STORE', 'Sawmill counter', 'STORE', 1, 2, 2, 0, '12 rang du Moulin', 'Lac-Etchemin', 'QC',
           'G0R 1S0', 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- printing ----

  @Test
  void theOriginalPrintsOnceAndCopiesTakeThePermission() throws Exception {
    Till boss = openTill();
    sql("UPDATE workstations SET receipt_printer_width = 'MM_58' WHERE id = ?", boss.workstationId());
    Till clerk = signIn(boss, cashier);
    long id = id(ok(201, pos("POST", CARTS, clerk, "{}")).get("cart"));
    assertCode(409, "NOT_COMPLETED", pos("POST", CARTS + "/" + id + "/receipts", clerk, null));
    sell(clerk, id);
    String receipts = CARTS + "/" + id + "/receipts";

    // the original, laid out for 58 mm paper, in the company's language (the walk-in has none)
    String key = UUID.randomUUID().toString();
    JsonNode first = ok(200, pos("POST", receipts, clerk, null, key));
    JsonNode print = first.get("print");
    assertEquals(1, print.get("printNo").asInt());
    assertEquals("RECEIPT", print.get("kind").asText());
    assertFalse(print.get("copy").asBoolean());
    assertEquals("fr", print.get("language").asText());
    assertEquals(clerk.employeeId(), print.get("employeeId").asLong());
    assertEquals(clerk.registerId(), print.get("registerId").asLong());
    JsonNode receipt = first.get("receipt");
    String receiptNo = "%04d-000001".formatted(clerk.registerId());
    assertEquals(receiptNo, receipt.get("receiptNo").asText());
    assertEquals("Scierie Acme inc.", receipt.get("company").get("name").asText());
    assertEquals(List.of("12 rang du Moulin", "Lac-Etchemin QC G0R 1S0"), texts(receipt.get("store")
        .get("addressLines")));
    assertEquals(clerk.employeeNo(), receipt.get("cashier").get("employeeNo").asText());
    assertTrue(receipt.get("customer").isNull(), "the walk-in isn't named");
    assertEquals("Bienvenue au comptoir", receipt.get("header").asText());
    assertEquals("Merci!", receipt.get("footer").asText());
    assertEquals("Retours acceptés dans les 30 jours avec ce reçu.", receipt.get("returnPolicy").asText());
    assertEquals(List.of("GST:TPS:123456789RT0001:0.63", "QST:TVQ:1234567890TQ0001:1.25"), taxes(receipt));
    assertEquals("14.38", receipt.get("total").asText());
    assertEquals("5.60", receipt.get("change").asText());
    assertEquals("0.02", receipt.get("cashRounding").asText());
    assertEquals("CODE128", receipt.get("barcode").get("format").asText());
    assertEquals(receiptNo, receipt.get("barcode").get("data").asText());
    JsonNode layout = first.get("layout");
    assertEquals(32, layout.get("columns").asInt());
    String plain = layout.get("plain").asText();
    assertTrue(plain.contains("\nT O T A L             1 4 , 3 8\n"), plain);
    assertTrue(plain.contains("\nTPS 123456789RT0001         0,63\n"), plain);
    assertTrue(plain.contains("\nMonnaie                     5,60\n"), plain);
    assertTrue(plain.contains("*" + receiptNo + "*"), plain);
    assertFalse(plain.contains("C O P I E"), plain);
    // the printer's bytes: a cash sale on a drawer wired to the printer opens it; no printer set yet
    assertTrue(first.get("printer").isNull());
    assertTrue(kicks(first), "the original of a cash sale opens the drawer");

    // a retry answers the same print
    HttpResponse<String> retried = pos("POST", receipts, clerk, null, key);
    assertEquals(200, retried.statusCode(), retried.body());
    assertEquals("true", retried.headers().firstValue(PosDrawerController.REPLAYED_HEADER).orElse(null));
    assertEquals(id(print), id(MySqlTestStack.json(retried).get("print")));

    // a copy takes pos.receipt.reprint: the supervisor's, marked on the paper
    assertCode(403, "PERMISSION_DENIED", pos("POST", receipts, clerk, null));
    JsonNode copy = ok(200, pos("POST", receipts, boss, null));
    assertEquals(2, copy.get("print").get("printNo").asInt());
    assertTrue(copy.get("print").get("copy").asBoolean());
    assertTrue(copy.get("layout").get("plain").asText().startsWith("          C O P I E\n"));
    assertFalse(kicks(copy), "a copy never opens the drawer");

    // a gift receipt is an original of its own, without prices
    JsonNode gift = ok(200, pos("POST", receipts, clerk, "{\"gift\": true}"));
    assertEquals(3, gift.get("print").get("printNo").asInt());
    assertEquals("GIFT", gift.get("print").get("kind").asText());
    assertFalse(gift.get("print").get("copy").asBoolean());
    assertTrue(gift.get("receipt").get("total").isNull());
    assertFalse(kicks(gift), "nor does a gift receipt");
    assertTrue(gift.get("receipt").get("tenders").isEmpty());
    assertTrue(gift.get("receipt").get("lines").get(0).get("amount").isNull());
    String giftPlain = gift.get("layout").get("plain").asText();
    assertTrue(giftPlain.startsWith("    R E Ç U - C A D E A U\n"), giftPlain);
    assertFalse(giftPlain.contains("14,38"), giftPlain);

    // in English, on wider paper
    JsonNode english = ok(200, pos("POST", receipts, boss, "{\"language\": \"en\", \"columns\": 48}"));
    assertEquals("en", english.get("print").get("language").asText());
    String englishPlain = english.get("layout").get("plain").asText();
    assertTrue(englishPlain.contains("\nSubtotal                                   12.50\n"), englishPlain);
    assertTrue(englishPlain.contains("\nGST 123456789RT0001                         0.63\n"), englishPlain);
    assertTrue(englishPlain.contains("Thank you!"), englishPlain);
    assertTrue(englishPlain.contains("C O P Y"), englishPlain);
    assertEquals(List.of("columns:TOO_SMALL", "gift:INVALID_TYPE", "language:INVALID_VALUE", "x:UNKNOWN_FIELD"),
        errors(pos("POST", receipts, boss, "{\"columns\": 20, \"gift\": \"yes\", \"language\": \"de\", \"x\": 1}")));
    assertCode(404, "NOT_FOUND", pos("POST", CARTS + "/999999/receipts", boss, null));

    // the back office previews it, marked COPY, and sees every print
    JsonNode preview = ok(200, send("GET", PosModule.TRANSACTIONS_PATH + "/" + id + "/receipt?columns=40", null,
        admin));
    assertTrue(preview.get("receipt").get("copy").asBoolean());
    assertEquals(40, preview.get("layout").get("columns").asInt());
    assertEquals(4, preview.get("prints").size());
    long next = id(ok(201, pos("POST", CARTS, clerk, "{}")).get("cart"));
    assertCode(409, "NOT_COMPLETED", send("GET", PosModule.TRANSACTIONS_PATH + "/" + next + "/receipt", null, admin));
    assertEquals(List.of("columns:INVALID_VALUE"), errors(send("GET", PosModule.TRANSACTIONS_PATH + "/" + id
        + "/receipt?columns=wide", null, admin)));
    JsonNode prints = ok(200, send("QUERY", PosModule.RECEIPT_PRINTS_PATH, """
        {"where": {"field": "transactionId", "op": "equals", "value": %d}}""".formatted(id), admin)).get("data");
    List<String> rows = new ArrayList<>();
    prints.forEach(p -> rows.add(p.get("printNo").asInt() + ":" + p.get("kind").asText() + ":"
        + p.get("isCopy").asBoolean()));
    assertEquals(List.of("1:RECEIPT:false", "2:RECEIPT:true", "3:GIFT:false", "4:RECEIPT:true"),
        rows.stream().sorted().toList());
    List<String> actions = new ArrayList<>();
    ok(200, send("GET", PosModule.TRANSACTIONS_PATH + "/" + id + "/history", null, admin)).get("data")
        .forEach(h -> actions.add(h.get("action").asText()));
    assertEquals(4, actions.stream().filter("RECEIPT_PRINTED"::equals).count(), actions.toString());
    // the printer on this computer: the answer says where the bytes go
    sql("UPDATE workstations SET receipt_printer_queue = 'EPSON_TM_T88V' WHERE id = ?", boss.workstationId());
    JsonNode queued = ok(200, pos("POST", receipts, boss, null));
    assertEquals("EPSON_TM_T88V", queued.get("printer").get("queue").asText());
    assertTrue(queued.get("printer").get("address").isNull());
  }

  // ---- the journal ----

  @Test
  void theTenderTypeSaysWhetherItsPaymentOpensTheDrawer() throws Exception {
    Till t = openTill();
    sql("UPDATE tender_types SET opens_drawer = FALSE WHERE id = ?", cash);
    try {
      long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
      sell(t, id);
      assertFalse(kicks(ok(200, pos("POST", CARTS + "/" + id + "/receipts", t, null))));
    } finally {
      sql("UPDATE tender_types SET opens_drawer = TRUE WHERE id = ?", cash);
    }
  }

  @Test
  void theJournalSearchesTheStoresCompletedAndVoidedTransactions() throws Exception {
    Till a = openTill();
    Till b = openTill();
    long sold = sell(a, id(ok(201, pos("POST", CARTS, a, "{}")).get("cart")));
    long voided = id(ok(201, pos("POST", CARTS, a, "{}")).get("cart"));
    scan(a, voided, "PLANK-1");
    ok(200, pos("POST", CARTS + "/" + voided + "/void", a, "{\"reasonCode\": \"MISTAKE\"}"));
    long other = sell(b, id(ok(201, pos("POST", CARTS, b, "{}")).get("cart")));
    long open = id(ok(201, pos("POST", CARTS, a, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + sold + "/receipts", a, null));

    // the store's, newest first, never an open cart
    JsonNode all = ok(200, pos("GET", JOURNAL, a, null));
    List<Long> ids = ids(all);
    assertTrue(ids.containsAll(List.of(other, voided, sold)), ids.toString());
    assertFalse(ids.contains(open));
    assertTrue(ids.indexOf(other) < ids.indexOf(voided) && ids.indexOf(voided) < ids.indexOf(sold), ids.toString());

    // one register's
    JsonNode mine = ok(200, pos("GET", JOURNAL + "?registerId=" + a.registerId(), a, null));
    assertEquals(List.of(voided, sold), ids(mine));
    assertTrue(mine.get("complete").asBoolean());
    JsonNode row = mine.get("data").get(1);
    assertEquals("%04d-000001".formatted(a.registerId()), row.get("receiptNo").asText());
    assertEquals("COMPLETED", row.get("status").asText());
    assertEquals(a.employeeNo(), row.get("employee").get("employeeNo").asText());
    assertEquals("14.38", row.get("total").asText());
    assertEquals("5.60", row.get("changeGiven").asText());
    assertEquals("CASH:20.00", row.get("tenders").get(0).get("code").asText() + ":"
        + row.get("tenders").get(0).get("amount").asText());
    assertEquals(1, row.get("prints").asInt());
    assertTrue(row.get("registerEntryId").asLong() > 0);
    assertEquals(a.registerId(), row.get("register").get("id").asLong());
    JsonNode voidRow = mine.get("data").get(0);
    assertEquals("VOIDED", voidRow.get("status").asText());
    assertEquals("MISTAKE", voidRow.get("voidReasonCode").asText());
    assertTrue(voidRow.get("receiptNo").isNull());

    // by status, receipt number, employee, date; in pages
    assertEquals(List.of(voided), ids(ok(200, pos("GET", JOURNAL + "?status=VOIDED&registerId=" + a.registerId(),
        a, null))));
    assertEquals(List.of(other), ids(ok(200, pos("GET", JOURNAL + "?receiptNo=" + "%04d-000001".formatted(
        b.registerId()), a, null))));
    assertEquals(List.of(other), ids(ok(200, pos("GET", JOURNAL + "?employeeId=" + b.employeeId(), a, null))));
    assertEquals(List.of(), ids(ok(200, pos("GET", JOURNAL + "?registerId=" + a.registerId() + "&to="
        + LocalDate.now().minusDays(10), a, null))));
    JsonNode page = ok(200, pos("GET", JOURNAL + "?registerId=" + a.registerId() + "&limit=1", a, null));
    assertEquals(List.of(voided), ids(page));
    assertFalse(page.get("complete").asBoolean());
    JsonNode next = ok(200, pos("GET", JOURNAL + "?registerId=" + a.registerId() + "&limit=1&cursor="
        + page.get("cursor").asText(), a, null));
    assertEquals(List.of(sold), ids(next));
    assertTrue(next.get("complete").asBoolean());

    assertEquals(List.of("from:INVALID_VALUE", "limit:INVALID_VALUE", "status:INVALID_VALUE"),
        errors(pos("GET", JOURNAL + "?status=OPEN&limit=0&from=today", a, null)));
    // a cashier doesn't read the journal
    assertCode(403, "PERMISSION_DENIED", pos("GET", JOURNAL, signIn(a, cashier), null));
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String token, String employeeNo,
      long employeeId) {
  }

  /** A cart of a plank and a cut (14.38), paid 20.00 in cash and completed; its id. */
  private static long sell(Till t, long cart) throws Exception {
    ok(200, pos("POST", CARTS + "/" + cart + "/scans", t, "{\"scans\": [{\"code\": \"PLANK-1\"}, {\"code\": \"P-2\"}]}"));
    ok(200, pos("POST", CARTS + "/" + cart + "/payments", t, "{\"tenderTypeId\": %d, \"amount\": \"20.00\"}"
        .formatted(cash)));
    assertEquals("COMPLETED", ok(200, pos("POST", CARTS + "/" + cart + "/complete", t, "{}")).get("cart")
        .get("status").asText());
    return cart;
  }

  private static void scan(Till t, long cart, String code) throws Exception {
    ok(200, pos("POST", CARTS + "/" + cart + "/scans", t, "{\"scans\": [{\"code\": \"%s\"}]}".formatted(code)));
  }

  /** A paired workstation of the store with a register on the till account, a supervisor signed in, its drawer open. */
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
    Till t = signIn(new Till(workstation, key, register, null, null, 0), supervisor);
    ok(200, pos("POST", DRAWER + "/open", t, null));
    return t;
  }

  /** Another employee with this POS role signed in on the same workstation. */
  private static Till signIn(Till t, long posRole) throws Exception {
    String employeeNo = "E" + (++codes);
    long employee = id(ok(201, send("POST", StaffModule.EMPLOYEES_PATH, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %d}"""
        .formatted(employeeNo, employeeNo, SITE, posRole), admin)));
    ok(200, send("POST", StaffModule.EMPLOYEES_PATH + "/" + employee + "/pin", "{\"pin\": \"" + PIN + "\"}", admin));
    String account = stack.login("STORE", PASSWORD);
    String token = ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "%s", "pin": "%s"}""".formatted(employeeNo, PIN), account, ACME,
        Map.of(DeviceKeys.HEADER, t.key()))).get("token").asText();
    return new Till(t.workstationId(), t.key(), t.registerId(), token, employeeNo, employee);
  }

  /** Whether the print's ESC/POS job opens the cash drawer (ESC p 0 25 250). */
  private static boolean kicks(JsonNode answer) {
    byte[] job = java.util.Base64.getDecoder().decode(answer.get("escpos").asText());
    assertEquals(0x1B, job[0], "the job starts with a reset");
    return new String(job, java.nio.charset.StandardCharsets.ISO_8859_1).contains("\u001Bp\u0000\u0019\u00FA");
  }

  private static List<String> taxes(JsonNode receipt) {
    List<String> out = new ArrayList<>();
    receipt.get("taxes").forEach(t -> out.add(t.get("code").asText() + ":" + t.get("label").asText() + ":"
        + t.get("registrationNo").asText() + ":" + new BigDecimal(t.get("amount").asText()).toPlainString()));
    return out;
  }

  private static List<Long> ids(JsonNode page) {
    List<Long> out = new ArrayList<>();
    page.get("data").forEach(r -> out.add(r.get("id").asLong()));
    return out;
  }

  private static List<String> texts(JsonNode list) {
    List<String> out = new ArrayList<>();
    list.forEach(n -> out.add(n.asText()));
    return out;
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
