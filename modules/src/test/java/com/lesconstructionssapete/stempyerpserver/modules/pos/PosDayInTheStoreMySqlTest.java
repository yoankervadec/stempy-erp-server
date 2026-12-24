package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import java.util.stream.Collectors;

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
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;

/**
 * The acceptance test of POS steps 4d and 4e (docs/ARCHITECTURE.md §33.15):
 * a day in the store, end to end against MySQL. Open with a float, sell in
 * cash (with change and the nickel rounding), by cheque, by card and split,
 * pay out, drop, print the receipts, close with a blind count that balances.
 * Then the Z report, the posted invoices, the sales register, the GL, the
 * stock, the customer ledger and the journal must agree to the cent.
 */
class PosDayInTheStoreMySqlTest {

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
  private static long till, safe, cards, cheques, receivables, revenue, gst, qst, rounding, overShort, expense,
      inventory, cogs;
  private static long cash, debit, visa, mc, cheque;
  private static long plank;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosDayInTheStoreMySqlTest.class, AuthSettings.defaults(),
        PosDayInTheStoreMySqlTest::seed);
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = account("1015");
    safe = account("1016");
    cards = account("1030");
    cheques = account("1040");
    receivables = account("1200");
    revenue = account("4000");
    gst = account("2310");
    qst = account("2320");
    rounding = account("5910");
    overShort = account("5900");
    expense = account("5100");
    inventory = account("1300");
    cogs = account("5000");
    cash = stack.idOf("tender_types", ACME, "CASH");
    debit = stack.idOf("tender_types", ACME, "DEBIT");
    visa = stack.idOf("tender_types", ACME, "VISA");
    mc = stack.idOf("tender_types", ACME, "MC");
    cheque = stack.idOf("tender_types", ACME, "CHEQUE");
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    long cad = stack.idOf("currencies", ACME, "CAD");
    walkIn = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Walk-in", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"}"""
        .formatted(cad), admin)));
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    ok(201, send("POST", "/pricing/reason-codes",
        "{\"code\": \"PAYOUT\", \"name\": \"Paid out\", \"kind\": \"PAID_OUT\", \"glAccountId\": %d}"
            .formatted(expense), admin));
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
                           province_code, country_code, is_enabled, created_at, updated_at) VALUES
          (10, 2, 'STORE', 'Sawmill counter', 'STORE', 1, 2, 2, 0, 'QC', 'CA', TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  @Test
  void aDayInTheStoreAgreesToTheCent() throws Exception {
    Till t = till();
    BigDecimal stockBefore = onHand(plank);

    // the morning: 100.00 in the drawer, from the safe
    long sessionId = ok(200, pos("POST", DRAWER + "/open", t, "{\"openingFloat\": {\"amount\": \"100.00\"}}"))
        .get("session").get("id").asLong();

    // four sales
    // A: a plank and a cut, 14.38, 20.00 in cash: 5.60 back, 0.02 rounded up
    JsonNode a = sale(t, List.of("PLANK-1", "P-2"), "14.38", List.of(pay(cash, "20.00")));
    // B: two planks, 23.00, a cheque
    JsonNode b = sale(t, List.of("PLANK-1", "PLANK-1"), "23.00", List.of(cheque(cheque, "23.00")));
    // C: a plank, 11.50, Visa
    JsonNode c = sale(t, List.of("PLANK-1"), "11.50", List.of(card(visa, "11.50")));
    // D: a plank and a cut, 14.38, 4.38 by Visa and 10.00 in cash: nothing back, nothing rounded
    JsonNode d = sale(t, List.of("PLANK-1", "P-2"), "14.38", List.of(card(visa, "4.38"), pay(cash, "10.00")));
    List<JsonNode> sales = List.of(a, b, c, d);

    // each receipt printed once, its total on it
    for (JsonNode sale : sales) {
      JsonNode printed = ok(200, pos("POST", CARTS + "/" + id(sale) + "/receipts", t, "{}"));
      assertFalse(printed.get("print").get("copy").asBoolean());
      assertTrue(printed.get("layout").get("plain").asText().contains(sale.get("receiptNo").asText()));
      assertEquals(0, new BigDecimal(sale.get("total").asText())
          .compareTo(new BigDecimal(printed.get("receipt").get("total").asText())));
    }

    // the afternoon: a paid out, a drop
    ok(201, pos("POST", DRAWER + "/paid-outs", t, """
        {"amount": "10.00", "reasonCode": "PAYOUT", "note": "Coffee"}"""));
    ok(201, pos("POST", DRAWER + "/drops", t, "{\"amount\": \"50.00\"}"));

    // what the drawer expects: 100 + 14.40 + 10.00 - 10 - 50 in cash; the cards and the cheque as taken
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", t, null));
    assertEquals("64.40", x.get("cashExpected").asText());
    assertEquals(List.of("CASH:64.40", "DEBIT:0.00", "VISA:15.88", "MC:0.00", "CHEQUE:23.00"), tenders(x));

    // the evening: a blind count that balances, 40.00 left for tomorrow, 24.40 to the safe
    JsonNode z = ok(200, pos("POST", DRAWER + "/close", t, """
        {"counts": [{"tenderTypeId": %d, "amount": "64.40"}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": "15.88"}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": "23.00"}], "closingFloat": "40.00"}""".formatted(cash, debit, visa,
        mc, cheque)));
    assertEquals("Z", z.get("report").asText());
    z.get("tenders").forEach(l -> assertEquals("0.00", l.get("overShort").asText(), l.toString()));
    assertEquals("24.40", z.get("cashToSafe").asText());
    JsonNode zSales = z.get("sales");
    assertEquals(4, zSales.get("transactions").asInt());
    assertEquals("63.26", money(zSales.get("total")));
    assertEquals("5.60", money(zSales.get("changeGiven")));
    assertEquals("0.02", money(zSales.get("cashRounding")));

    // the receipts: one register, numbered without a gap
    assertEquals(List.of(1, 2, 3, 4).stream().map(n -> "%04d-%06d".formatted(t.registerId(), n)).toList(),
        sales.stream().map(s -> s.get("receiptNo").asText()).toList());

    // the invoices: one per sale, their totals the Z report's
    BigDecimal invoiced = BigDecimal.ZERO;
    for (JsonNode sale : sales) {
      JsonNode invoice = ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + sale.get("invoiceId").asLong(),
          null, admin));
      assertEquals(sale.get("receiptNo").asText(), invoice.get("customerReference").asText());
      assertEquals(money(sale.get("total")), money(invoice.get("total")));
      invoiced = invoiced.add(new BigDecimal(invoice.get("total").asText()));
    }
    assertEquals("63.26", invoiced.setScale(2).toPlainString());

    // the sales register: the same total; what was kept less the rounding is what was sold
    BigDecimal total = BigDecimal.ZERO, paid = BigDecimal.ZERO, onAccount = BigDecimal.ZERO;
    for (JsonNode sale : sales) {
      JsonNode entry = ok(200, send("GET", SalesModule.REGISTER_PATH + "/" + sale.get("registerEntryId").asLong(),
          null, admin));
      total = total.add(new BigDecimal(entry.get("total").asText()));
      paid = paid.add(new BigDecimal(entry.get("paidAmount").asText()));
      onAccount = onAccount.add(new BigDecimal(entry.get("onAccount").asText()));
    }
    assertEquals("63.26", total.setScale(2).toPlainString());
    assertEquals("63.28", paid.setScale(2).toPlainString());
    assertEquals("0.00", onAccount.setScale(2).toPlainString());

    // the GL: the drawer's entries, the invoices' (with their cost) and the tenders', by account
    String tenderEntries = sales.stream().map(s -> s.get("journalEntryId").asText()).collect(Collectors.joining(
        ", "));
    String invoiceIds = sales.stream().map(s -> s.get("invoiceId").asText()).collect(Collectors.joining(", "));
    Map<Long, BigDecimal> balances = balances("""
        SELECT e.id FROM gl_journal_entries e WHERE
          (e.source_type = 'pos.session' AND e.source_id = %d)
          OR (e.source_type = 'pos.cash-movement'
              AND e.source_id IN (SELECT id FROM pos_cash_movements WHERE session_id = %d))
          OR e.id IN (%s)
          OR e.id IN (SELECT journal_entry_id FROM posted_sales_invoices WHERE id IN (%s))"""
        .formatted(sessionId, sessionId, tenderEntries, invoiceIds));
    assertEquals(new BigDecimal("40.00"), balances.get(till), "the till holds what stays in the drawer");
    assertEquals(new BigDecimal("-25.60"), balances.get(safe), "100 out, 50 dropped and 24.40 back at the close");
    assertEquals(new BigDecimal("15.88"), balances.get(cards));
    assertEquals(new BigDecimal("23.00"), balances.get(cheques));
    assertEquals(new BigDecimal("0.00"), balances.get(receivables), "every receipt paid in full");
    assertEquals(new BigDecimal("-55.00"), balances.get(revenue));
    assertEquals(new BigDecimal("-8.26"), balances.get(gst).add(balances.get(qst)), "the taxes of 63.26");
    assertEquals(new BigDecimal("-0.02"), balances.get(rounding));
    assertEquals(new BigDecimal("10.00"), balances.get(expense));
    assertEquals(new BigDecimal("20.00"), balances.get(cogs), "five planks at 4.00");
    assertEquals(new BigDecimal("-20.00"), balances.get(inventory));
    assertNull(balances.get(overShort), "nothing over or short");
    assertEquals(new BigDecimal("0.00"), balances.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add),
        "debits equal credits");
    assertEquals(12, balances.size(), balances.toString());

    // the stock: five planks out of the yard
    assertEquals(0, stockBefore.subtract(new BigDecimal("5")).compareTo(onHand(plank)));

    // the customer ledger: each invoice and its payment, nothing left open
    JsonNode ledger = ok(200, send("QUERY", SalesModule.LEDGER_PATH, """
        {"where": {"field": "customerId", "op": "equals", "value": %d}, "sort": [{"field": "id"}]}"""
        .formatted(walkIn), admin)).get("data");
    List<String> lines = new ArrayList<>();
    ledger.forEach(e -> lines.add(e.get("entryType").asText() + ":" + money(e.get("amount")) + ":"
        + money(e.get("openAmount"))));
    assertEquals(List.of("INVOICE:14.38:0.00", "PAYMENT:-14.38:0.00", "INVOICE:23.00:0.00", "PAYMENT:-23.00:0.00",
        "INVOICE:11.50:0.00", "PAYMENT:-11.50:0.00", "INVOICE:14.38:0.00", "PAYMENT:-14.38:0.00"), lines);

    // the journal: the four, newest first, each printed once
    JsonNode journal = ok(200, pos("GET", PosReceiptController.JOURNAL_PATH + "?sessionId=" + sessionId, t, null));
    List<Long> listed = new ArrayList<>();
    journal.get("data").forEach(r -> {
      listed.add(r.get("id").asLong());
      assertEquals(1, r.get("prints").asInt(), r.toString());
    });
    assertEquals(List.of(id(d), id(c), id(b), id(a)), listed);
    assertTrue(journal.get("complete").asBoolean());
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String token, long employeeId) {
  }

  /** A cart of these codes, its total checked, paid and completed: the completed cart. */
  private static JsonNode sale(Till t, List<String> codes, String total, List<String> payments) throws Exception {
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    String scans = codes.stream().map(c -> "{\"code\": \"" + c + "\"}").collect(Collectors.joining(", "));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + id + "/scans", t, "{\"scans\": [" + scans + "]}"))
        .get("cart");
    assertEquals(total, money(cart.get("total")));
    for (String p : payments) {
      ok(200, pos("POST", CARTS + "/" + id + "/payments", t, p));
    }
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}", UUID.randomUUID().toString()))
        .get("cart");
    assertEquals("COMPLETED", done.get("status").asText());
    return done;
  }

  private static String pay(long tender, String amount) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\"}".formatted(tender, amount);
  }

  private static String card(long tender, String amount) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\", \"reference\": \"A1\", \"cardLast4\": \"4242\"}"
        .formatted(tender, amount);
  }

  private static String cheque(long tender, String amount) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\", \"reference\": \"101\", \"bank\": \"BNC\"}"
        .formatted(tender, amount);
  }

  /** A paired workstation of the store with a register on the till account, a supervisor signed in. */
  private static Till till() throws Exception {
    JsonNode w = ok(201, send("POST", WorkstationController.PATH, "{\"code\": \"T1\", \"siteId\": %d}"
        .formatted(SITE), admin));
    long workstation = id(w);
    String key = ok(200, send("POST", WorkstationController.PATH + "/" + workstation + "/pair", """
        {"version": %d, "installId": "%s", "host": "T1", "platform": "win", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID()), admin)).get("deviceKey").asText();
    sql("UPDATE workstations SET cash_drawer = 'RECEIPT_PRINTER' WHERE id = ?", workstation);
    long register = id(ok(201, send("POST", PosModule.REGISTERS_PATH, """
        {"code": "T1", "name": "Till", "storeId": %d, "workstationId": %d, "cashAccountId": %d}"""
        .formatted(store, workstation, till), admin)));
    long employee = id(ok(201, send("POST", StaffModule.EMPLOYEES_PATH, """
        {"employeeNo": "E1", "name": "Marie", "homeSiteId": %d, "posRoleId": %d}""".formatted(SITE, supervisor),
        admin)));
    ok(200, send("POST", StaffModule.EMPLOYEES_PATH + "/" + employee + "/pin", "{\"pin\": \"" + PIN + "\"}", admin));
    String account = stack.login("STORE", PASSWORD);
    String token = ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "E1", "pin": "%s"}""".formatted(PIN), account, ACME, Map.of(DeviceKeys.HEADER, key)))
        .get("token").asText();
    return new Till(workstation, key, register, token, employee);
  }

  /** Debits less credits by account over these entries, 2 decimals; an account without lines is absent. */
  private static Map<Long, BigDecimal> balances(String entryIds) throws SQLException {
    Map<Long, BigDecimal> out = new HashMap<>();
    try (var c = stack.dataSource().getConnection(); var ps = c.prepareStatement(
        "SELECT account_id, SUM(debit - credit) FROM gl_journal_lines WHERE entry_id IN (" + entryIds + ")"
            + " GROUP BY account_id"); var rs = ps.executeQuery()) {
      while (rs.next()) {
        out.put(rs.getLong(1), rs.getBigDecimal(2).setScale(2));
      }
    }
    return out;
  }

  private static BigDecimal onHand(long product) throws SQLException {
    try (var c = stack.dataSource().getConnection(); var ps = c.prepareStatement(
        "SELECT COALESCE(SUM(on_hand), 0) FROM inventory_balances WHERE product_id = ?")) {
      ps.setLong(1, product);
      try (var rs = ps.executeQuery()) {
        assertTrue(rs.next());
        return rs.getBigDecimal(1);
      }
    }
  }

  private static String money(JsonNode n) {
    return new BigDecimal(n.asText()).setScale(2).toPlainString();
  }

  private static List<String> tenders(JsonNode report) {
    List<String> out = new ArrayList<>();
    report.get("tenders").forEach(l -> out.add(l.get("code").asText() + ":" + l.get("expected").asText()));
    return out;
  }

  private static long account(String accountNo) {
    return stack.idOf("gl_accounts", "account_no", ACME, accountNo);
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
}
