package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;

/**
 * Payments in the back office, step 7b1 (docs/ARCHITECTURE.md §33.15 step 7)
 * against MySQL: a payment posted with its number, its GL entry and its
 * ledger entry applied the oldest due date first or as listed, a credit left
 * open and applied later, applications undone, a payment reversed, retries
 * replayed, refusals that take no number, permissions, and two payments of
 * one invoice at once.
 */
class SalesPaymentsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final String PAYMENTS = SalesModule.PAYMENTS_PATH;
  private static final String LEDGER = SalesModule.LEDGER_PATH;
  private static final String APPLICATIONS = SalesModule.APPLICATIONS_PATH;
  private static final String BALANCE = "/sales/reports/customer-balance?customerId=";
  private static final String DATE = "2026-11-15";
  private static final String PAID = "2026-12-01";
  private static final long ACME = 2;
  private static final long U1 = 2;
  private static final long U2 = 3;
  private static final long U3 = 4;

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin; // U1: ADMINISTRATOR
  private static String clerk; // U2: posts and applies payments, doesn't reverse them
  private static String reader; // U3: reads payments and the ledger only

  private static long cad, unit, bolts, cheque, transfer;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SalesPaymentsMySqlTest.class, AuthSettings.defaults(), SalesPaymentsMySqlTest::seed);
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    clerk = stack.login("U2", PASSWORD);
    reader = stack.login("U3", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());
    cad = stack.idOf("currencies", ACME, "CAD");
    unit = stack.idOf("units_of_measure", ACME, "UN");
    cheque = stack.idOf("payment_methods", ACME, "CHEQUE"); // from the ca-accounts profile
    transfer = stack.idOf("payment_methods", ACME, "TRANSFER");
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\":\"2026-01-01\"}", admin));
    long hardware = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"HW\",\"description\":\"Hardware\"}", admin)));
    bolts = id(ok(201, send("POST", "/masterdata/products", """
        {"type": "NON_INVENTORY", "productNo": "BOLT", "name": "Bolts", "unitAmount": "100.0000", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d}""".formatted(cad, unit, hardware), admin)));
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.companyWith(ACME, "ACME", TestSeed.WITH_ACCOUNTS);
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Clerk", ACME).user(U3, "U3", "Reader", ACME);
    seed.member(U1, ACME).member(U2, ACME).member(U3, ACME);
    seed.role(ACME, 11, "CLERK", List.of("sales.payment.read", "sales.payment.post", "sales.customerLedger.read",
        "sales.customerLedger.apply", "masterdata.customer.read"));
    seed.role(ACME, 12, "READER", List.of("sales.payment.read", "sales.customerLedger.read"));
    seed.administrator(U1, ACME).assign(U2, ACME, 11).assign(U3, ACME, 12);
    seed.employee(ACME, "S1", "Staff 1", U1);
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static JsonNode refused(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    JsonNode body = MySqlTestStack.json(r);
    assertEquals(code, body.get("code").asText(), r.body());
    return body;
  }

  /** The field errors of a 422, field -> code. */
  private static Map<String, String> fieldErrors(HttpResponse<String> r) throws Exception {
    JsonNode body = refused(422, "VALIDATION_FAILED", r);
    Map<String, String> out = new HashMap<>();
    body.get("errors").forEach(e -> out.put(e.get("field").asText(), e.get("code").asText()));
    return out;
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static void assertAmount(String expected, JsonNode value) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(value.asText())),
        "expected " + expected + ", was " + value);
  }

  private static long customer(String name) throws Exception {
    return id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "%s", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4",
         "creditLimit": "100000"}""".formatted(name, cad), admin)));
  }

  /** A posted invoice of {@code quantity} bolts (114.98 each with Quebec taxes) due on {@code due}: its ledger entry. */
  private static long invoice(long customer, int quantity, String due) throws Exception {
    long draft = id(ok(201, send("POST", INVOICES, """
        {"customerId": %d, "invoiceDate": "%s", "dueDate": "%s", "lines": [{"productId": %d, "quantity": "%d"}]}"""
        .formatted(customer, DATE, due, bolts, quantity), admin)));
    ok(200, send("POST", INVOICES + "/" + draft + "/post", null, admin));
    return entryOf("SALES_INVOICE", draft);
  }

  private static long entryOf(String sourceType, long sourceId) throws Exception {
    JsonNode rows = ok(200, send("QUERY", LEDGER, """
        {"where": {"and": [{"field": "sourceType", "op": "equals", "value": "%s"},
                           {"field": "sourceId", "op": "equals", "value": %d}]},
         "sort": [{"field": "id", "dir": "asc"}]}""".formatted(sourceType, sourceId), admin)).get("data");
    return id(rows.get(0));
  }

  private static JsonNode entry(long id) throws Exception {
    return ok(200, send("GET", LEDGER + "/" + id, null, admin));
  }

  private static void assertOpen(String expected, long entryId) throws Exception {
    assertAmount(expected, entry(entryId).get("openAmount"));
  }

  /** The applications in force of a payment's (or any) entry, applied-to id -> amount. */
  private static Map<Long, BigDecimal> applied(long entryId) throws Exception {
    JsonNode rows = ok(200, send("QUERY", APPLICATIONS, """
        {"where": {"and": [{"field": "entryId", "op": "equals", "value": %d},
                           {"field": "unappliedAt", "op": "isNull", "value": true}]}}""".formatted(entryId), admin)).get("data");
    Map<Long, BigDecimal> out = new HashMap<>();
    rows.forEach(r -> out.put(r.get("appliedToEntryId").asLong(), new BigDecimal(r.get("amount").asText())));
    return out;
  }

  private static HttpResponse<String> pay(long customer, long method, String amount, String more, String token)
      throws Exception {
    return send("POST", PAYMENTS, """
        {"customerId": %d, "paymentDate": "%s", "paymentMethodId": %d, "amount": "%s"%s}"""
        .formatted(customer, PAID, method, amount, more), token);
  }

  private static long paymentCount() {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, "SELECT COUNT(*) FROM sales_payments",
        rs -> rs.getLong(1)).orElseThrow());
  }

  /** The lines of a journal entry, account number -> signed amount (debits above zero). */
  private static Map<String, BigDecimal> journal(long entryId) throws Exception {
    JsonNode e = ok(200, send("GET", "/gl/journal-entries/" + entryId, null, admin));
    Map<String, BigDecimal> out = new HashMap<>();
    e.get("lines").forEach(l -> out.merge(l.get("accountNo").asText(),
        new BigDecimal(l.get("debit").asText()).subtract(new BigDecimal(l.get("credit").asText())), BigDecimal::add));
    return out;
  }

  // ---- posting ----

  @Test
  void aPaymentSettlesTheOldestDueDatesFirstAndLeavesTheRestAsACredit() throws Exception {
    long c = customer("Oldest first");
    long late = invoice(c, 2, "2026-12-30"); // 229.95
    long early = invoice(c, 1, "2026-11-20"); // 114.98
    long middle = invoice(c, 1, "2026-12-10"); // 114.98

    JsonNode p = ok(201, pay(c, cheque, "400.00", ", \"reference\": \"CHQ 1234\"", clerk));
    assertTrue(p.get("paymentNo").asText().matches("PAY-\\d{6}"), p.toString());
    assertEquals("POSTED", p.get("status").asText());
    assertEquals("CHQ 1234", p.get("reference").asText());
    assertAmount("400.00", p.get("amount"));
    assertEquals(PAID, p.get("paymentDate").asText());
    assertEquals(false, p.get("_meta").get("can").get("update").asBoolean(), p.toString());

    // the GL: the cheque's account (the bank, from the profile) against receivables
    Map<String, BigDecimal> lines = journal(p.get("journalEntryId").asLong());
    assertEquals(0, new BigDecimal("400.00").compareTo(lines.get("1010")), lines.toString());
    assertEquals(0, new BigDecimal("-400.00").compareTo(lines.get("1200")), lines.toString());

    // the ledger: the oldest due dates settled in full, the newest in part, nothing left on the payment
    long ledgerEntry = p.get("ledgerEntryId").asLong();
    JsonNode le = entry(ledgerEntry);
    assertEquals("PAYMENT", le.get("entryType").asText());
    assertEquals("SALES_PAYMENT", le.get("sourceType").asText());
    assertEquals(p.get("paymentNo").asText(), le.get("sourceNo").asText());
    assertAmount("-400.00", le.get("amount"));
    assertAmount("0", le.get("openAmount"));
    assertOpen("0", early);
    assertOpen("0", middle);
    assertOpen("59.91", late); // 229.95 - (400 - 114.98 - 114.98)
    Map<Long, BigDecimal> apps = applied(ledgerEntry);
    assertEquals(3, apps.size(), apps.toString());
    assertEquals(0, new BigDecimal("170.04").compareTo(apps.get(late)), apps.toString());

    // more than is owed: the rest stays open as a credit, and the balance goes below zero
    JsonNode more = ok(201, pay(c, transfer, "100.00", "", clerk));
    assertOpen("0", late);
    assertOpen("-40.09", more.get("ledgerEntryId").asLong());
    assertAmount("-40.09", ok(200, send("GET", BALANCE + c, null, admin)).get("balance"));

    // the numbers follow each other; the history shows the posting
    assertEquals(Integer.parseInt(p.get("paymentNo").asText().substring(4)) + 1,
        Integer.parseInt(more.get("paymentNo").asText().substring(4)));
    JsonNode history = ok(200, send("GET", PAYMENTS + "/" + id(p) + "/history", null, admin)).get("data");
    assertEquals("POSTED", history.get(0).get("action").asText(), history.toString());
  }

  @Test
  void aPaymentIsAppliedAsListedOrNotAtAll() throws Exception {
    long c = customer("As listed");
    long a = invoice(c, 1, "2026-11-20");
    long b = invoice(c, 1, "2026-12-20");

    // the newer one only, and part of it
    JsonNode p = ok(201, pay(c, cheque, "100.00", """
        , "applications": [{"entryId": %d, "amount": "60.00"}]""".formatted(b), clerk));
    assertOpen("114.98", a);
    assertOpen("54.98", b);
    assertOpen("-40.00", p.get("ledgerEntryId").asLong());

    // none: everything left open on the account
    JsonNode none = ok(201, pay(c, cheque, "50.00", ", \"applications\": []", clerk));
    assertOpen("-50.00", none.get("ledgerEntryId").asLong());
    assertOpen("114.98", a);
    assertTrue(applied(none.get("ledgerEntryId").asLong()).isEmpty());
  }

  @Test
  void aRefusedPaymentTakesNoNumberAndPostsNothing() throws Exception {
    long c = customer("Refusals");
    long other = customer("Someone else");
    long a = invoice(c, 1, "2026-11-20");
    long theirs = invoice(other, 1, "2026-11-20");
    long before = paymentCount();

    Map<String, String> errors = fieldErrors(send("POST", PAYMENTS, "{\"amount\": \"0\", \"color\": \"red\"}",
        clerk));
    assertEquals("REQUIRED", errors.get("customerId"));
    assertEquals("REQUIRED", errors.get("paymentMethodId"));
    assertEquals("TOO_SMALL", errors.get("amount"));
    assertEquals("UNKNOWN_FIELD", errors.get("color"));

    errors = fieldErrors(pay(999_999, 999_999, "10.001", "", clerk));
    assertEquals("INVALID_REFERENCE", errors.get("customerId"));
    assertEquals("INVALID_REFERENCE", errors.get("paymentMethodId"));
    assertEquals("TOO_MANY_DECIMALS", errors.get("amount"));

    // the applications: another customer's entry, more than open, more than the payment
    errors = fieldErrors(pay(c, cheque, "100.00", """
        , "applications": [{"entryId": %d, "amount": "10"}, {"entryId": %d, "amount": "200"}]"""
        .formatted(theirs, a), clerk));
    assertEquals("ENTRY_OTHER_CUSTOMER", errors.get("applications[0].entryId"));
    assertEquals("OVER_OPEN_AMOUNT", errors.get("applications[1].amount"));
    errors = fieldErrors(pay(c, cheque, "10.00", """
        , "applications": [{"entryId": %d, "amount": "11"}]""".formatted(a), clerk));
    assertEquals("OVER_AVAILABLE", errors.get("applications"));

    // a disabled method
    long method = id(ok(201, send("POST", SalesModule.PAYMENT_METHODS_PATH, """
        {"code": "OLD", "name": "Old", "glAccountId": %d, "isEnabled": false}"""
        .formatted(stack.idOf("gl_accounts", "account_no", ACME, "1010")), admin)));
    assertEquals("DISABLED", fieldErrors(pay(c, method, "10", "", clerk)).get("paymentMethodId"));

    assertEquals(before, paymentCount());
    assertOpen("114.98", a);
    // the next one still follows the last posted number: nothing was taken
    JsonNode next = ok(201, pay(c, cheque, "1.00", "", clerk));
    JsonNode last = ok(200, send("QUERY", PAYMENTS, """
        {"where": {"field": "id", "op": "lessThan", "value": %d}, "sort": [{"field": "id", "dir": "desc"}]}"""
        .formatted(id(next)), admin)).get("data");
    if (!last.isEmpty()) {
      assertEquals(Integer.parseInt(last.get(0).get("paymentNo").asText().substring(4)) + 1,
          Integer.parseInt(next.get("paymentNo").asText().substring(4)));
    }
  }

  @Test
  void aRetryWithTheSameKeyAnswersTheFirstPayment() throws Exception {
    long c = customer("Retried");
    String body = """
        {"customerId": %d, "paymentDate": "%s", "paymentMethodId": %d, "amount": "25.00"}"""
        .formatted(c, PAID, cheque);
    long before = paymentCount();
    var first = stack.send("POST", PAYMENTS, body, clerk, ACME, Map.of("Idempotency-Key", "pay-retry-1"));
    var again = stack.send("POST", PAYMENTS, body, clerk, ACME, Map.of("Idempotency-Key", "pay-retry-1"));
    assertEquals(201, first.statusCode(), first.body());
    assertEquals(201, again.statusCode(), again.body());
    assertEquals("true", again.headers().firstValue("Idempotent-Replayed").orElse(null));
    assertEquals(id(MySqlTestStack.json(first)), id(MySqlTestStack.json(again)));
    assertEquals(before + 1, paymentCount());
    // the same key with another body is refused
    refused(409, "IDEMPOTENCY_KEY_REUSED", stack.send("POST", PAYMENTS, body.replace("25.00", "26.00"), clerk,
        ACME, Map.of("Idempotency-Key", "pay-retry-1")));
  }

  // ---- applying later ----

  @Test
  void aCreditIsAppliedLaterAndApplicationsAreUndone() throws Exception {
    long c = customer("Later");
    JsonNode p = ok(201, pay(c, transfer, "150.00", "", clerk)); // nothing owed yet: all of it a credit
    long credit = p.get("ledgerEntryId").asLong();
    assertOpen("-150.00", credit);
    refused(409, "NOTHING_TO_SETTLE", send("POST", LEDGER + "/" + credit + "/apply", null, clerk));

    long a = invoice(c, 1, "2026-11-20");
    long b = invoice(c, 1, "2026-12-20");
    // the action is offered on what has something open
    assertTrue(entry(credit).get("_meta").get("actions").toString().contains("apply"));
    JsonNode after = ok(200, send("POST", LEDGER + "/" + credit + "/apply", null, clerk));
    assertAmount("0", after.get("openAmount"));
    assertOpen("0", a);
    assertOpen("79.96", b); // 114.98 - 35.02

    // one application undone: both entries have it open again
    JsonNode rows = ok(200, send("QUERY", APPLICATIONS, """
        {"where": {"and": [{"field": "entryId", "op": "equals", "value": %d},
                           {"field": "appliedToEntryId", "op": "equals", "value": %d}]}}"""
        .formatted(credit, b), admin)).get("data");
    long app = id(rows.get(0));
    JsonNode undone = ok(200, send("POST", APPLICATIONS + "/" + app + "/unapply", null, clerk));
    assertTrue(!undone.get("unappliedAt").isNull(), undone.toString());
    assertOpen("114.98", b);
    assertOpen("-35.02", credit);
    refused(409, "ALREADY_UNAPPLIED", send("POST", APPLICATIONS + "/" + app + "/unapply", null, clerk));

    // every application of the credit undone, then applied as listed, from the invoice's side
    ok(200, send("POST", LEDGER + "/" + credit + "/unapply", null, clerk));
    assertOpen("-150.00", credit);
    assertOpen("114.98", a);
    refused(409, "NOTHING_APPLIED", send("POST", LEDGER + "/" + credit + "/unapply", null, clerk));
    ok(200, send("POST", LEDGER + "/" + b + "/apply", """
        {"applications": [{"entryId": %d, "amount": "100"}]}""".formatted(credit), clerk));
    assertOpen("14.98", b);
    assertOpen("-50.00", credit);
    assertEquals(0, new BigDecimal("100").compareTo(applied(b).get(credit)));

    // a settled entry has nothing to apply; the balance never moved
    ok(200, send("POST", LEDGER + "/" + credit + "/apply", null, clerk)); // the rest to a
    refused(409, "NOTHING_OPEN", send("POST", LEDGER + "/" + credit + "/apply", null, clerk));
    assertAmount("79.96", ok(200, send("GET", BALANCE + c, null, admin)).get("balance"));
  }

  @Test
  void aCreditNotePostedAsBeforeIsAnApplicationThatCanBeUndone() throws Exception {
    long c = customer("Credit note");
    long inv = invoice(c, 2, "2026-11-20");
    long draft = id(ok(201, send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "invoiceDate": "%s", "creditedInvoiceId": %d,
         "lines": [{"productId": %d, "quantity": "1"}]}""".formatted(DATE,
        entry(inv).get("sourceId").asLong(), bolts), admin)));
    ok(200, send("POST", INVOICES + "/" + draft + "/post", null, admin));
    long cn = entryOf("SALES_INVOICE", draft);
    assertOpen("114.97", inv);
    assertEquals(0, new BigDecimal("114.98").compareTo(applied(cn).get(inv)));

    ok(200, send("POST", LEDGER + "/" + cn + "/unapply", null, clerk));
    assertOpen("229.95", inv);
    assertOpen("-114.98", cn);
  }

  // ---- reversal ----

  @Test
  void reversingAPaymentMakesWhatItPaidOwedAgain() throws Exception {
    long c = customer("Bounced");
    long a = invoice(c, 1, "2026-11-20");
    JsonNode p = ok(201, pay(c, cheque, "200.00", "", clerk)); // a settled, 85.02 left open
    long pe = p.get("ledgerEntryId").asLong();

    // the clerk may not; before the payment's own date is refused
    assertEquals(403, send("POST", PAYMENTS + "/" + id(p) + "/reverse", "{}", clerk).statusCode());
    assertEquals("BEFORE_PAYMENT", fieldErrors(send("POST", PAYMENTS + "/" + id(p) + "/reverse",
        "{\"reversalDate\": \"2026-11-30\"}", admin)).get("reversalDate"));
    refused(409, "VERSION_CONFLICT", send("POST", PAYMENTS + "/" + id(p) + "/reverse",
        "{\"version\": 99}", admin));

    JsonNode r = ok(200, send("POST", PAYMENTS + "/" + id(p) + "/reverse", """
        {"reversalDate": "2026-12-05", "reason": "NSF"}""", admin));
    assertEquals("REVERSED", r.get("status").asText());
    assertEquals("2026-12-05", r.get("reversalDate").asText());
    assertEquals("NSF", r.get("reversalReason").asText());
    assertEquals(U1, r.get("reversedBy").asLong());
    assertTrue(r.get("_meta").get("actions").isEmpty(), r.toString());

    // the GL: the mirror entry, linked to the payment's
    long mirror = r.get("reversalJournalEntryId").asLong();
    Map<String, BigDecimal> lines = journal(mirror);
    assertEquals(0, new BigDecimal("-200.00").compareTo(lines.get("1010")), lines.toString());
    assertEquals(0, new BigDecimal("200.00").compareTo(lines.get("1200")), lines.toString());
    assertEquals(mirror, ok(200, send("GET", "/gl/journal-entries/" + p.get("journalEntryId").asLong(), null,
        admin)).get("reversedById").asLong());

    // the ledger: the invoice owed again, the payment and its reversal settling each other
    assertOpen("114.98", a);
    assertOpen("0", pe);
    JsonNode rows = ok(200, send("QUERY", LEDGER, """
        {"where": {"and": [{"field": "customerId", "op": "equals", "value": %d},
                           {"field": "entryType", "op": "equals", "value": "PAYMENT_REVERSAL"}]}}"""
        .formatted(c), admin)).get("data");
    assertEquals(1, rows.size());
    assertAmount("200.00", rows.get(0).get("amount"));
    assertAmount("0", rows.get(0).get("openAmount"));
    assertEquals("2026-12-05", rows.get(0).get("entryDate").asText());
    assertAmount("114.98", ok(200, send("GET", BALANCE + c, null, admin)).get("balance"));

    // once only; its applications stay
    refused(409, "PAYMENT_ALREADY_REVERSED", send("POST", PAYMENTS + "/" + id(p) + "/reverse", null, admin));
    refused(409, "ENTRY_REVERSED", send("POST", LEDGER + "/" + pe + "/unapply", null, clerk));
    refused(409, "NOTHING_OPEN", send("POST", LEDGER + "/" + pe + "/apply", null, clerk));
    JsonNode history = ok(200, send("GET", PAYMENTS + "/" + id(p) + "/history", null, admin)).get("data");
    assertEquals("REVERSED", history.get(0).get("action").asText(), history.toString());
  }

  @Test
  void aPaymentWithNothingAppliedIsReversedToo() throws Exception {
    long c = customer("Reversed credit");
    JsonNode p = ok(201, pay(c, cheque, "30.00", "", clerk));
    ok(200, send("POST", PAYMENTS + "/" + id(p) + "/reverse", null, admin));
    assertOpen("0", p.get("ledgerEntryId").asLong());
    assertAmount("0", ok(200, send("GET", BALANCE + c, null, admin)).get("balance"));
  }

  // ---- permissions, the form, the customer ----

  @Test
  void readersReadAndOnlyHoldersPostOrApply() throws Exception {
    long c = customer("Permissions");
    long a = invoice(c, 1, "2026-11-20");
    assertEquals(403, pay(c, cheque, "10", "", reader).statusCode());
    assertEquals(403, send("POST", LEDGER + "/" + a + "/apply", null, reader).statusCode());
    JsonNode p = ok(201, pay(c, cheque, "10", "", clerk));
    ok(200, send("GET", PAYMENTS + "/" + id(p), null, reader));
    assertEquals(403, send("POST", LEDGER + "/" + a + "/unapply", null, reader).statusCode());

    // the create form: dated the work date
    JsonNode form = ok(200, send("GET", PAYMENTS + "/new", null, clerk));
    assertTrue(!form.get("paymentDate").isNull(), form.toString());
    // never changed or deleted by the generic routes
    assertEquals(404, send("PATCH", PAYMENTS + "/" + id(p), "{\"version\": 0, \"amount\": \"5\"}", admin)
        .statusCode());

    // a customer with a payment can't be deleted
    long paying = customer("Only paid");
    ok(201, pay(paying, cheque, "5", "", clerk));
    JsonNode cust = ok(200, send("GET", "/masterdata/customers/" + paying, null, admin));
    refused(409, "RECORD_LOCKED", send("DELETE", "/masterdata/customers/" + paying + "?version="
        + cust.get("version").asLong(), null, admin));
  }

  @Test
  void aPaymentMethodNeedsAnAccountThatTakesPostings() throws Exception {
    long heading = id(ok(201, send("POST", "/gl/accounts", """
        {"accountNo": "1000", "name": "Cash and banks", "accountType": "ASSET", "isHeading": true}""", admin)));
    Map<String, String> errors = fieldErrors(send("POST", SalesModule.PAYMENT_METHODS_PATH, """
        {"code": "HEAD", "name": "Heading", "glAccountId": %d}""".formatted(heading), admin));
    assertEquals("HEADING_ACCOUNT", errors.get("glAccountId"));
    errors = fieldErrors(send("POST", SalesModule.PAYMENT_METHODS_PATH, "{\"code\": \"NONE\", \"name\": \"None\"}",
        admin));
    assertEquals("REQUIRED", errors.get("glAccountId"));
  }

  // ---- at once ----

  @Test
  void twoPaymentsOfOneInvoiceAtOnceSettleItOnce() throws Exception {
    long c = customer("Concurrent");
    long a = invoice(c, 1, "2026-11-20"); // 114.98
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    List<JsonNode> posted = new ArrayList<>();
    try {
      List<Callable<HttpResponse<String>>> calls = List.<Callable<HttpResponse<String>>>of(
          () -> {
            start.await();
            return pay(c, cheque, "100.00", "", clerk);
          },
          () -> {
            start.await();
            return pay(c, cheque, "100.00", "", clerk);
          });
      List<Future<HttpResponse<String>>> results = calls.stream().map(pool::submit).toList();
      start.countDown();
      for (Future<HttpResponse<String>> f : results) {
        posted.add(ok(201, f.get()));
      }
    } finally {
      pool.shutdownNow();
    }
    assertOpen("0", a);
    BigDecimal left = BigDecimal.ZERO;
    for (JsonNode p : posted) {
      left = left.add(new BigDecimal(entry(p.get("ledgerEntryId").asLong()).get("openAmount").asText()));
    }
    assertEquals(0, new BigDecimal("-85.02").compareTo(left), "200 paid, 114.98 settled once");
  }
}
