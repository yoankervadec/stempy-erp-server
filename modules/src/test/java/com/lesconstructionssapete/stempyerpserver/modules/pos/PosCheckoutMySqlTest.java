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
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesModule;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffModule;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;

/**
 * Pay and complete (docs/ARCHITECTURE.md §33.5, §33.13, §33.15 step 4d)
 * against MySQL: cash rounded to the nickel with change, cards and cheques
 * with their references, split payments and voided ones, the refusals, an
 * idempotent completion, and what it posts: the invoice, the stock, the
 * tenders' entry with the store's dimension, the customer ledger, the sales
 * register and the drawer's expected amounts.
 */
class PosCheckoutMySqlTest {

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
  private static long till, cards, receivables, rounding;
  private static long cash, debit, visa, mc, cheque;
  private static long plank;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosCheckoutMySqlTest.class, AuthSettings.defaults(), PosCheckoutMySqlTest::seed);
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = account("1015");
    cards = account("1030");
    receivables = account("1200");
    rounding = account("5910");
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
    plank = product("P-1", "2x6x12", "INVENTORY", "10.00", cad, unit, category);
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

  // ---- cash ----

  @Test
  void cashIsRoundedToTheNickelGivesChangeAndCompletesOnce() throws Exception {
    Till t = openTill();
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    assertCode(409, "EMPTY_CART", pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "5")));
    JsonNode scanned = ok(200, pos("POST", CARTS + "/" + id + "/scans", t, """
        {"scans": [{"code": "PLANK-1"}, {"code": "P-2"}]}"""));
    // 12.50 + GST 0.63 + QST 1.25
    assertEquals("14.38", money(scanned.get("cart").get("total")));
    JsonNode checkout = scanned.get("checkout");
    assertEquals("14.38", money(checkout.get("balance")));
    assertEquals("14.40", money(checkout.get("cashDue")));
    assertFalse(checkout.get("settled").asBoolean());
    BigDecimal stockBefore = onHand(plank);

    // not paid yet
    JsonNode due = MySqlTestStack.json(assertStatus(409, pos("POST", CARTS + "/" + id + "/complete", t, "{}")));
    assertEquals("BALANCE_DUE", due.get("code").asText());

    // cash in whole nickels, and nothing a card takes
    assertEquals(List.of("amount:NOT_WHOLE_NICKELS"), errors(pos("POST", CARTS + "/" + id + "/payments", t,
        pay(cash, "14.38"))));
    assertEquals(List.of("cardLast4:NOT_APPLICABLE", "reference:NOT_APPLICABLE"), errors(pos("POST", CARTS + "/"
        + id + "/payments", t, """
        {"tenderTypeId": %d, "amount": "20", "reference": "X", "cardLast4": "1234"}""".formatted(cash))));
    assertEquals(List.of("amount:TOO_SMALL"), errors(pos("POST", CARTS + "/" + id + "/payments", t,
        pay(cash, "-5"))));
    assertEquals(List.of("amount:MUST_BE_POSITIVE"), errors(pos("POST", CARTS + "/" + id + "/payments", t,
        card(visa, "0", "4242"))));

    // 20.00 for 14.40 due: 5.60 back, 0.02 rounded up
    String payKey = UUID.randomUUID().toString();
    JsonNode paid = ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "20.00"), payKey));
    checkout = paid.get("checkout");
    assertTrue(checkout.get("settled").asBoolean(), checkout.toString());
    assertEquals("20.00", money(checkout.get("paid")));
    assertEquals("5.60", money(checkout.get("change")));
    assertEquals("0.02", money(checkout.get("cashRounding")));
    assertEquals(1, checkout.get("payments").size());
    JsonNode payment = checkout.get("payments").get(0);
    assertEquals("CASH", payment.get("tenderType").get("code").asText());
    assertEquals("APPROVED", payment.get("status").asText());
    assertEquals(t.employeeId(), payment.get("employeeId").asLong());
    // a retry takes nothing more
    HttpResponse<String> retried = pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "20.00"), payKey);
    assertEquals(200, retried.statusCode(), retried.body());
    assertEquals("true", retried.headers().firstValue(PosDrawerController.REPLAYED_HEADER).orElse(null));
    assertEquals(1, MySqlTestStack.json(retried).get("checkout").get("payments").size());

    // paid: nothing more taken, and the cart doesn't change under its payments
    assertCode(409, "ALREADY_PAID", pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "1")));
    long version = paid.get("cart").get("version").asLong();
    JsonNode held = MySqlTestStack.json(assertStatus(409, pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "note": "More"}""".formatted(version))));
    assertEquals("CART_HAS_PAYMENTS", held.get("code").asText());
    assertCode(409, "CART_HAS_PAYMENTS", pos("POST", CARTS + "/" + id + "/suspend", t, "{}"));
    assertCode(409, "VERSION_CONFLICT", pos("POST", CARTS + "/" + id + "/complete", t,
        "{\"version\": %d}".formatted(version + 1)));

    // complete, then a retry after a timeout: one receipt, one invoice
    String key = UUID.randomUUID().toString();
    String body = "{\"version\": %d}".formatted(version);
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, body, key)).get("cart");
    HttpResponse<String> again = pos("POST", CARTS + "/" + id + "/complete", t, body, key);
    assertEquals(200, again.statusCode(), again.body());
    assertEquals("true", again.headers().firstValue(PosDrawerController.REPLAYED_HEADER).orElse(null));
    assertCode(409, "CART_NOT_OPEN", pos("POST", CARTS + "/" + id + "/complete", t, "{}"));
    assertEquals("COMPLETED", done.get("status").asText());
    String receiptNo = "%04d-000001".formatted(t.registerId());
    assertEquals(receiptNo, done.get("receiptNo").asText());
    assertEquals(receiptNo, MySqlTestStack.json(again).get("cart").get("receiptNo").asText());
    assertEquals(walkIn, done.get("invoicedCustomerId").asLong(), "no customer: the store's walk-in");
    assertEquals(t.employeeId(), done.get("completedByEmployeeId").asLong());
    assertEquals("14.40", money(done.get("paidAmount")));
    assertEquals("5.60", money(done.get("changeGiven")));
    assertEquals("0.02", money(done.get("cashRounding")));
    assertEquals(1L, ((Number) row("SELECT COUNT(*) FROM posted_sales_invoices WHERE customer_reference = ?",
        receiptNo)).longValue());

    // the invoice, posted at the session's date, its stock out of the yard
    long invoiceId = done.get("invoiceId").asLong();
    JsonNode invoice = ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + invoiceId, null, admin));
    assertEquals("14.38", money(invoice.get("total")));
    assertEquals(receiptNo, invoice.get("customerReference").asText());
    assertEquals(walkIn, invoice.get("customerId").asLong());
    assertEquals(done.get("businessDate").asText(), invoice.get("invoiceDate").asText());
    assertEquals(0, stockBefore.subtract(BigDecimal.ONE).compareTo(onHand(plank)), "one plank out");

    // the tenders' entry: the till keeps 14.40, the rounding's 0.02, the receivable is paid; tagged MILL
    long entryId = done.get("journalEntryId").asLong();
    JsonNode entry = assertEntry(entryId, Map.of(till, "14.40"), Map.of(receivables, "14.38", rounding, "0.02"));
    entry.get("lines").forEach(l -> assertEquals("{\"STORE\":\"MILL\"}", l.get("dimensions").toString()));
    assertEquals(CheckoutJournal.SOURCE, entry.get("sourceType").asText());
    assertEquals(id, entry.get("sourceId").asLong());

    // the customer ledger: the invoice, and the payment applied to it; nothing left open
    JsonNode ledger = ok(200, send("QUERY", SalesModule.LEDGER_PATH, """
        {"where": {"field": "customerId", "op": "equals", "value": %d}, "sort": [{"field": "id"}]}"""
        .formatted(walkIn), admin)).get("data");
    List<String> lines = new ArrayList<>();
    for (JsonNode e : ledger) {
      if (e.get("sourceNo").asText().equals(receiptNo) || e.get("sourceId").asLong() == invoiceId) {
        lines.add(e.get("entryType").asText() + ":" + money(e.get("amount")) + ":" + money(e.get("openAmount")));
      }
    }
    assertEquals(List.of("INVOICE:14.38:0.00", "PAYMENT:-14.38:0.00"), lines);

    // the register: what was paid, the change, the rounding, nothing on account
    JsonNode register = ok(200, send("GET", SalesModule.REGISTER_PATH + "/" + done.get("registerEntryId").asLong(),
        null, admin));
    assertEquals("POS_TRANSACTION", register.get("sourceType").asText());
    assertEquals(receiptNo, register.get("sourceNo").asText());
    assertEquals("14.38", money(register.get("total")));
    assertEquals("14.40", money(register.get("paidAmount")));
    assertEquals("5.60", money(register.get("changeGiven")));
    assertEquals("0.02", money(register.get("cashRounding")));
    assertEquals("0.00", money(register.get("onAccount")));
    assertEquals(5, register.get("links").size());

    // the drawer expects the cash kept
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", t, null));
    assertEquals("14.40", x.get("cashExpected").asText());
    assertEquals(1, x.get("sales").get("transactions").asInt());
    assertEquals("14.38", money(x.get("sales").get("total")));
    assertEquals("5.60", money(x.get("sales").get("changeGiven")));
  }

  // ---- cards, cheques, voids ----

  @Test
  void cardsAndChequesTakeTheirReferencesAndSplitWithCash() throws Exception {
    Till t = openTill();
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode scanned = ok(200, pos("POST", CARTS + "/" + id + "/scans", t, "{\"scans\": [{\"code\": \"PLANK-1\"}]}"));
    // 10.00 + GST 0.50 + QST 1.00
    assertEquals("11.50", money(scanned.get("cart").get("total")));
    String payments = CARTS + "/" + id + "/payments";

    // a card takes its approval and its last 4 digits; never more than what is left
    assertEquals(List.of("cardLast4:REQUIRED", "reference:REQUIRED"), errors(pos("POST", payments, t,
        pay(visa, "5"))));
    assertEquals(List.of("cardLast4:INVALID_VALUE"), errors(pos("POST", payments, t, card(visa, "5", "12a4"))));
    assertEquals(List.of("tenderTypeId:INVALID_REFERENCE"), errors(pos("POST", payments, t, pay(999999, "5"))));
    assertEquals(List.of("bank:NOT_APPLICABLE"), errors(pos("POST", payments, t, """
        {"tenderTypeId": %d, "amount": "5", "reference": "A1", "cardLast4": "4242", "bank": "BNC"}"""
        .formatted(visa))));
    assertEquals(List.of("amount:CHANGE_NOT_ALLOWED"), errors(pos("POST", payments, t, card(visa, "20", "4242"))));
    JsonNode checkout = ok(200, pos("POST", payments, t, card(visa, "5.00", "4242"))).get("checkout");
    assertEquals("6.50", money(checkout.get("balance")));
    JsonNode visaPayment = checkout.get("payments").get(0);
    assertEquals("A1", visaPayment.get("reference").asText());
    assertEquals("4242", visaPayment.get("cardLast4").asText());

    // a cheque takes its number and its bank
    assertEquals(List.of("bank:REQUIRED", "reference:REQUIRED"), errors(pos("POST", payments, t,
        pay(cheque, "3"))));
    checkout = ok(200, pos("POST", payments, t, """
        {"tenderTypeId": %d, "amount": "3.00", "reference": "101", "bank": "BNC"}""".formatted(cheque)))
        .get("checkout");
    assertEquals("3.50", money(checkout.get("balance")));
    long chequePayment = id(checkout.get("payments").get(1));

    // the cart can't be voided under its payments; the cheque comes back off
    assertCode(409, "CART_HAS_PAYMENTS", pos("POST", CARTS + "/" + id + "/void", t,
        "{\"reasonCode\": \"MISTAKE\"}"));
    checkout = ok(200, pos("POST", payments + "/" + chequePayment + "/void", t, null)).get("checkout");
    assertEquals("6.50", money(checkout.get("balance")));
    assertEquals("VOIDED", checkout.get("payments").get(1).get("status").asText());
    assertEquals(t.employeeId(), ((Number) row("SELECT voided_by_employee_id FROM pos_cart_lines WHERE id = ?",
        chequePayment)).longValue());
    assertCode(409, "PAYMENT_NOT_APPROVED", pos("POST", payments + "/" + chequePayment + "/void", t, null));
    assertCode(404, "NOT_FOUND", pos("POST", payments + "/999999/void", t, null));
    assertCode(409, "BALANCE_DUE", pos("POST", CARTS + "/" + id + "/complete", t, "{}"));

    // the rest in cash, exactly: nothing to round
    checkout = ok(200, pos("POST", payments, t, pay(cash, "6.50"))).get("checkout");
    assertTrue(checkout.get("settled").asBoolean());
    assertEquals("0.00", money(checkout.get("change")));
    assertEquals("0.00", money(checkout.get("cashRounding")));
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    assertEquals("%04d-000001".formatted(t.registerId()), done.get("receiptNo").asText(),
        "each register numbers its own receipts");
    assertEquals("11.50", money(done.get("paidAmount")));
    assertEntry(done.get("journalEntryId").asLong(), Map.of(cards, "5.00", till, "6.50"),
        Map.of(receivables, "11.50"));

    // the back office reads the payments, the voided one included
    JsonNode rows = ok(200, send("QUERY", PosModule.PAYMENTS_PATH, """
        {"where": {"field": "transactionId", "op": "equals", "value": %d}}""".formatted(id), admin)).get("data");
    List<String> statuses = new ArrayList<>();
    rows.forEach(r -> statuses.add(r.get("paymentNo").asInt() + ":" + r.get("status").asText()));
    assertEquals(List.of("1:APPROVED", "2:VOIDED", "3:APPROVED"), statuses.stream().sorted().toList());

    // the drawer: cash kept, each card at its takings
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", t, null));
    assertEquals("6.50", x.get("cashExpected").asText());
    assertEquals(List.of("CASH:6.50", "DEBIT:0.00", "VISA:5.00", "MC:0.00", "CHEQUE:0.00"), tenders(x));
    // a close that counts what was taken balances
    JsonNode z = ok(200, pos("POST", DRAWER + "/close", t, """
        {"counts": [{"tenderTypeId": %d, "amount": "6.50"}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": "5.00"}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": 0}], "closingFloat": "0"}""".formatted(cash, debit, visa, mc,
        cheque)));
    z.get("tenders").forEach(l -> assertEquals("0.00", l.get("overShort").asText(), l.toString()));
  }

  // ---- the live tables and the finished ones (§33.4) ----

  @Test
  void aCartMixesProductsAndPaymentsAndMovesToTheTransactionsWhenItCompletes() throws Exception {
    Till t = openTill();
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + id + "/scans", t, "{\"scans\": [{\"code\": \"PLANK-1\"}, {\"code\": \"P-2\"}]}"));
    // 14.38 with taxes: a card, then a card voided
    JsonNode paid = ok(200, pos("POST", CARTS + "/" + id + "/payments", t, card(visa, "4.38", "4242")));
    long visaLine = id(paid.get("checkout").get("payments").get(0));
    paid = ok(200, pos("POST", CARTS + "/" + id + "/payments", t, card(mc, "1.00", "5555")));
    long mcLine = id(paid.get("checkout").get("payments").get(1));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + id + "/payments/" + mcLine + "/void", t, null)).get("cart");
    assertEquals(List.of("1:SALE", "2:SALE", "3:PAYMENT:4.38:APPROVED", "4:PAYMENT:1.00:VOIDED"), kinds(cart));
    JsonNode line = cart.get("lines").get(2);
    assertEquals(visaLine, id(line), "the payment's id is its line's");
    assertEquals("4242", line.get("cardLast4").asText());
    assertEquals(visa, line.get("tenderTypeId").asLong());
    assertTrue(line.get("productId").isNull() && line.get("lineAmount").isNull(), line.toString());
    assertTrue(cart.get("lines").get(0).get("paymentStatus").isNull());
    assertFalse(cart.has("receiptNo"), "a live cart has no completion fields");

    // live: in the live tables only
    assertEquals(List.of(1L, 4L, 0L, 0L), counts(id));
    assertEquals(kinds(cart), kinds(ok(200, send("GET", PosModule.CARTS_PATH + "/" + id, null, admin))));
    assertCode(404, "NOT_FOUND", send("GET", PosModule.TRANSACTIONS_PATH + "/" + id, null, admin));

    // completed: a header, linking its invoice, its entries and its payments
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "10")));
    JsonNode answer = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}"));
    JsonNode done = answer.get("cart");
    assertEquals(id, id(done));
    assertFalse(done.has("lines"));
    assertEquals(2, done.get("lineCount").asInt());
    assertTrue(done.get("returnedTotal").isNull());
    assertEquals(List.of(0L, 0L, 1L, 3L), counts(id));
    assertEquals(3, answer.get("checkout").get("payments").size());
    JsonNode record = ok(200, send("GET", PosModule.TRANSACTIONS_PATH + "/" + id, null, admin));
    List<String> payments = new ArrayList<>();
    record.get("payments").forEach(p -> payments.add(p.get("paymentNo").asInt() + ":" + money(p.get("amount")) + ":"
        + p.get("status").asText()));
    assertEquals(List.of("1:4.38:APPROVED", "2:1.00:VOIDED", "3:10.00:APPROVED"), payments);
    assertEquals(visaLine, id(record.get("payments").get(0)), "a payment keeps its line's id");
    assertCode(404, "NOT_FOUND", send("GET", PosModule.CARTS_PATH + "/" + id, null, admin));
    // what its FactBoxes list
    JsonNode sold = ok(200, send("QUERY", SalesModule.POSTED_INVOICE_LINES_PATH, """
        {"where": {"field": "invoiceId", "op": "equals", "value": %d}}""".formatted(done.get("invoiceId").asLong()),
        admin)).get("data");
    assertEquals(2, sold.size());
    JsonNode links = ok(200, send("QUERY", SalesModule.REGISTER_LINKS_PATH, """
        {"where": {"field": "entryId", "op": "equals", "value": %d}}"""
        .formatted(done.get("registerEntryId").asLong()), admin)).get("data");
    List<String> linked = new ArrayList<>();
    links.forEach(l -> linked.add(l.get("kind").asText()));
    assertTrue(linked.containsAll(List.of("INVOICE", "GL_ENTRY", "CUSTOMER_LEDGER_ENTRY")), linked.toString());
    // its history starts at the cart
    List<String> actions = new ArrayList<>();
    ok(200, send("GET", PosModule.TRANSACTIONS_PATH + "/" + id + "/history", null, admin)).get("data")
        .forEach(h -> actions.add(h.get("action").asText()));
    assertTrue(actions.containsAll(List.of("CREATED", "COMPLETED")), actions.toString());
  }

  @Test
  void aChangeOfTheLinesLeavesThePaymentsAlone() throws Exception {
    Till t = openTill();
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + id + "/scans", t, "{\"scans\": [{\"code\": \"PLANK-1\"}]}"));
    JsonNode paid = ok(200, pos("POST", CARTS + "/" + id + "/payments", t, card(visa, "5", "4242")));
    long payment = id(paid.get("checkout").get("payments").get(0));
    // voided, so the cart may change again
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + id + "/payments/" + payment + "/void", t, null)).get("cart");
    long product = id(cart.get("lines").get(0));

    // sent back by id, between two products: kept, and numbered after them
    cart = ok(200, lines(t, cart, "{\"id\": %d}, {\"id\": %d}, {\"productId\": %d, \"quantity\": \"2\"}"
        .formatted(product, payment, plank))).get("cart");
    assertEquals(List.of("1:SALE", "2:SALE", "3:PAYMENT:5.00:VOIDED"), kinds(cart));
    // left out: kept, where a product left out goes
    cart = ok(200, lines(t, cart, "{\"id\": %d}".formatted(product))).get("cart");
    assertEquals(List.of("1:SALE", "2:PAYMENT:5.00:VOIDED"), kinds(cart));
    assertEquals(payment, id(cart.get("lines").get(1)));

    // never written there; the errors name the lines as sent
    assertEquals(List.of("lines[1].id:UNKNOWN_LINE"), errors(lines(t, cart,
        "{\"id\": %d}, {\"id\": %d, \"paymentAmount\": \"1\"}".formatted(product, payment))));
    assertEquals(List.of("lines[1].lineKind:INVALID_VALUE"), errors(lines(t, cart,
        "{\"id\": %d}, {\"lineKind\": \"PAYMENT\", \"productId\": %d, \"quantity\": \"1\"}".formatted(product,
            plank))));
    assertEquals(List.of("lines[1].quantity:MUST_BE_POSITIVE"), errors(lines(t, cart,
        "{\"id\": %d}, {\"id\": %d, \"quantity\": \"-1\"}".formatted(payment, product))));
  }

  @Test
  void aVoidedCartMovesToTheTransactionsWithItsPayments() throws Exception {
    Till t = openTill();
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + id + "/scans", t, "{\"scans\": [{\"code\": \"PLANK-1\"}]}"));
    long payment = id(ok(200, pos("POST", CARTS + "/" + id + "/payments", t, card(visa, "5", "4242")))
        .get("checkout").get("payments").get(0));
    ok(200, pos("POST", CARTS + "/" + id + "/payments/" + payment + "/void", t, null));
    JsonNode voided = ok(200, pos("POST", CARTS + "/" + id + "/void", t, "{\"reasonCode\": \"MISTAKE\"}"))
        .get("cart");
    assertEquals("VOIDED", voided.get("status").asText());
    assertEquals("MISTAKE", voided.get("voidReasonCode").asText());
    assertFalse(voided.has("lines"));
    assertEquals(1, voided.get("lineCount").asInt());
    assertEquals(payment, id(voided.get("payments").get(0)));
    assertEquals(List.of(0L, 0L, 1L, 1L), counts(id));
    // what was on it is in its history
    String history = ok(200, send("GET", PosModule.TRANSACTIONS_PATH + "/" + id + "/history", null, admin)).toString();
    assertTrue(history.contains("PLANK-1") && history.contains("VOIDED"), history);
    // the register takes its next cart, under an id never used
    assertTrue(id(ok(201, pos("POST", CARTS, t, "{}")).get("cart")) > id);
  }

  @Test
  void bothRecordsHaveTheirLinesTableAndFactBoxes() throws Exception {
    JsonNode cart = meta("posCart"), transaction = meta("posTransaction");
    assertEquals(List.of("customerBalance", "customerStatistics"), factboxes(cart));
    assertEquals(List.of("customerBalance", "customerStatistics", "documents", "products", "receiptPrints"),
        factboxes(transaction));
    String lines = cart.get("layout").get("collections").toString();
    for (String column : List.of("lineKind", "productId", "lineAmount", "paymentAmount", "paymentStatus")) {
      assertTrue(lines.contains("\"" + column + "\""), column + " among the lines: " + lines);
    }
    String payments = transaction.get("layout").get("collections").toString();
    for (String column : List.of("tenderTypeId", "amount", "status")) {
      assertTrue(payments.contains("\"" + column + "\""), column + " among the payments: " + payments);
    }
    for (String list : List.of("posCartLine", "posPayment", "postedSalesInvoiceLine", "salesRegisterLink")) {
      meta(list);
    }
  }

  @Test
  void aFinishedTransactionKeepsEveryFieldOfItsCart() {
    // what is only the live tables' own: one open cart per register, the soft delete
    assertEquals(List.of(), missing(PosCart.DEF, PosTransaction.DEF));
  }

  private static List<String> missing(EntityDefinition<?> live, EntityDefinition<?> finished) {
    List<String> kept = finished.fields().stream().map(f -> f.name() + ":" + f.column()).toList();
    return live.fields().stream().map(f -> f.name() + ":" + f.column())
        .filter(f -> !kept.contains(f) && !f.endsWith(":open_key") && !f.endsWith(":deleted_at")).toList();
  }

  private static JsonNode meta(String key) throws Exception {
    for (JsonNode r : ok(200, send("GET", "/meta", null, admin)).get("resources")) {
      if (r.get("key").asText().equals(key)) {
        return r;
      }
    }
    throw new AssertionError("no resource " + key);
  }

  private static List<String> factboxes(JsonNode resource) {
    List<String> keys = new ArrayList<>();
    resource.get("layout").get("factboxes").forEach(f -> keys.add(f.get("name").asText()));
    return keys.stream().sorted().toList();
  }

  /** The cart's lines as "lineNo:kind", a payment's with its amount and status. */
  private static List<String> kinds(JsonNode cart) {
    List<String> out = new ArrayList<>();
    cart.get("lines").forEach(l -> out.add(l.get("lineNo").asInt() + ":" + l.get("lineKind").asText()
        + (l.get("lineKind").asText().equals("PAYMENT")
            ? ":" + money(l.get("paymentAmount")) + ":" + l.get("paymentStatus").asText() : "")));
    return out;
  }

  /** Its rows: live, live lines, finished, payments. */
  private static List<Long> counts(long id) {
    return List.of(count("pos_carts", "id", id), count("pos_cart_lines", "transaction_id", id),
        count("pos_transactions", "id", id), count("pos_payments", "transaction_id", id));
  }

  private static long count(String table, String column, long id) {
    return ((Number) row("SELECT COUNT(*) FROM " + table + " WHERE " + column + " = ?", id)).longValue();
  }

  private static HttpResponse<String> lines(Till t, JsonNode cart, String lines) throws Exception {
    return pos("PATCH", CARTS + "/" + id(cart), t, "{\"version\": %d, \"lines\": [%s]}"
        .formatted(cart.get("version").asLong(), lines));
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

  private static BigDecimal onHand(long product) {
    Object v = row("SELECT COALESCE(SUM(on_hand), 0) FROM inventory_balances WHERE product_id = ?", product);
    return new BigDecimal(v.toString());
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

  private static List<String> tenders(JsonNode report) {
    List<String> out = new ArrayList<>();
    report.get("tenders").forEach(l -> out.add(l.get("code").asText() + ":" + l.get("expected").asText()));
    return out;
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

  /** A 422's errors as "field:CODE", sorted. */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":"
        + e.get("code").asText()));
    return out.stream().sorted().toList();
  }
}
