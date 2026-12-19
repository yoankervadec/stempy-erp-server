package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;

/**
 * Sales on account, step 7a (docs/ARCHITECTURE.md §33.15 step 7) against
 * MySQL: due dates from the customer's payment terms or the setup's, the
 * ledger entries' due dates, the credit check when a back-office invoice
 * posts (no account, over the limit, the override permission, credit notes
 * lowering the balance, two posts at once), and the customer's balance.
 */
class CustomerCreditMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final String BALANCE = "/sales/reports/customer-balance?customerId=";
  private static final String DATE = "2026-11-15";
  private static final long ACME = 2;
  private static final long U1 = 2;
  private static final long U2 = 3;
  private static final long U3 = 4;

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin; // U1: ADMINISTRATOR, so past any credit limit
  private static String poster; // U2: drafts and posts, reads the ledger, no override
  private static String clerk; // U3: drafts only, no ledger

  private static long cad, unit, bolts;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(CustomerCreditMySqlTest.class, AuthSettings.defaults(),
        CustomerCreditMySqlTest::seed);
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    poster = stack.login("U2", PASSWORD);
    clerk = stack.login("U3", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());
    cad = stack.idOf("currencies", ACME, "CAD");
    unit = stack.idOf("units_of_measure", ACME, "UN");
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
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Poster", ACME).user(U3, "U3", "Clerk", ACME);
    seed.member(U1, ACME).member(U2, ACME).member(U3, ACME);
    seed.role(ACME, 11, "POSTER", List.of("sales.invoice.read", "sales.invoice.create", "sales.invoice.update",
        "sales.invoice.post", "sales.customerLedger.read", "masterdata.customer.read"));
    seed.role(ACME, 12, "CLERK", List.of("sales.invoice.read", "sales.invoice.create", "sales.invoice.update"));
    seed.administrator(U1, ACME).assign(U2, ACME, 11).assign(U3, ACME, 12);
    seed.employee(ACME, "S1", "Staff 1", U1).employee(ACME, "S2", "Staff 2", U2).employee(ACME, "S3", "Staff 3", U3);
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

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static void assertAmount(String expected, JsonNode value) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(value.asText())),
        "expected " + expected + ", was " + value);
  }

  /** A Quebec customer; {@code more} adds fields (with a leading comma). */
  private static long customer(String name, String more) throws Exception {
    return id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "%s", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"%s}"""
        .formatted(name, cad, more), admin)));
  }

  /** A draft of {@code quantity} bolts (229.95 with Quebec taxes for 2); {@code header} with a leading comma. */
  private static JsonNode draft(long customer, String header, int quantity) throws Exception {
    return ok(201, send("POST", INVOICES, """
        {"customerId": %d, "invoiceDate": "%s"%s, "lines": [{"productId": %d, "quantity": "%d"}]}"""
        .formatted(customer, DATE, header, bolts, quantity), admin));
  }

  private static HttpResponse<String> post(long invoice, String token) throws Exception {
    return send("POST", INVOICES + "/" + invoice + "/post", null, token);
  }

  private static long postedCount() {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, "SELECT COUNT(*) FROM posted_sales_invoices",
        rs -> rs.getLong(1)).orElseThrow());
  }

  private static JsonNode setup() throws Exception {
    return ok(200, send("QUERY", SalesModule.SETUP_PATH, "{}", admin)).get("data").get(0);
  }

  private static void defaultDays(long days) throws Exception {
    JsonNode s = setup();
    ok(200, send("PATCH", SalesModule.SETUP_PATH + "/" + id(s), "{\"version\": %d, \"defaultPaymentDays\": %d}"
        .formatted(s.get("version").asLong(), days), admin));
  }

  // ---- due dates ----

  @Test
  void aDraftIsDueAfterTheCustomersTermsElseTheSetups() throws Exception {
    assertEquals(30, setup().get("defaultPaymentDays").asLong()); // V27's default
    long ownTerms = customer("Own terms", ", \"paymentDays\": 15, \"creditLimit\": \"10000\"");
    long noTerms = customer("No terms", ", \"creditLimit\": \"10000\"");

    assertEquals("2026-11-30", draft(ownTerms, "", 1).get("dueDate").asText());
    assertEquals("2026-12-15", draft(noTerms, "", 1).get("dueDate").asText());
    defaultDays(45);
    try {
      assertEquals("2026-12-30", draft(noTerms, "", 1).get("dueDate").asText());
      assertEquals("2026-11-30", draft(ownTerms, "", 1).get("dueDate").asText());
      // a date sent is kept
      assertEquals("2026-11-20", draft(noTerms, ", \"dueDate\": \"2026-11-20\"", 1).get("dueDate").asText());
    } finally {
      defaultDays(30);
    }

    // terms are checked
    JsonNode bad = refused(422, "VALIDATION_FAILED", send("POST", "/masterdata/customers", """
        {"name": "Bad", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4",
         "paymentDays": 400}"""
        .formatted(cad), admin));
    assertEquals(1, bad.get("errors").size(), bad.toString());
    assertEquals("paymentDays", bad.get("errors").get(0).get("field").asText());
  }

  @Test
  void aLedgerEntryFallsDueWithItsInvoiceAndACreditOnItsOwnDate() throws Exception {
    long c = customer("Due dates", ", \"paymentDays\": 10, \"creditLimit\": \"10000\"");
    long invoice = id(draft(c, "", 2));
    ok(200, post(invoice, poster));
    long credit = id(ok(201, send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "creditedInvoiceId": %d, "invoiceDate": "2026-11-18",
         "lines": [{"productId": %d, "quantity": "1", "unitPrice": "100"}]}""".formatted(invoice, bolts), admin)));
    ok(200, post(credit, admin));

    JsonNode entries = ok(200, send("QUERY", SalesModule.LEDGER_PATH, """
        {"where": {"field": "customerId", "op": "equals", "value": %d}, "sort": [{"field": "id", "dir": "asc"}]}"""
        .formatted(c), admin)).get("data");
    assertEquals(2, entries.size());
    assertEquals("INVOICE", entries.get(0).get("entryType").asText());
    assertEquals("2026-11-25", entries.get(0).get("dueDate").asText());
    assertEquals("CREDIT_NOTE", entries.get(1).get("entryType").asText());
    assertEquals("2026-11-18", entries.get(1).get("dueDate").asText());
  }

  // ---- the credit check at posting ----

  @Test
  void aCustomerWithoutALimitHasNoAccountUnlessTheUserMayOverride() throws Exception {
    long c = customer("No account", "");
    long invoice = id(draft(c, "", 2));
    long before = postedCount();

    JsonNode body = refused(409, "NO_CREDIT_ACCOUNT", post(invoice, poster));
    assertTrue(body.get("detail").asText().contains("CA"), body.toString()); // names the customer number
    assertEquals(before, postedCount()); // nothing posted, no number taken

    ok(200, post(invoice, admin)); // the administrator holds sales.invoice.overCreditLimit
  }

  @Test
  void anInvoiceOverTheLimitIsRefusedAndACreditNoteMakesRoom() throws Exception {
    long c = customer("Limited", ", \"creditLimit\": \"500\"");
    long first = id(draft(c, "", 2)); // 229.95
    ok(200, post(first, poster));
    ok(200, post(id(draft(c, "", 2)), poster)); // 459.90: within 500

    long third = id(draft(c, "", 2));
    long before = postedCount();
    JsonNode body = refused(409, "OVER_CREDIT_LIMIT", post(third, poster));
    assertTrue(body.get("detail").asText().contains("459,90"), body.toString()); // in French, to the cent
    assertEquals(before, postedCount());

    // a credit note is never refused, and lowers the balance
    long credit = id(ok(201, send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "creditedInvoiceId": %d, "invoiceDate": "%s",
         "lines": [{"productId": %d, "quantity": "2"}]}""".formatted(first, DATE, bolts), poster)));
    ok(200, post(credit, poster));
    ok(200, post(third, poster)); // 459.90 again

    // a limit of 0 is an account with no credit
    long zero = customer("Zero", ", \"creditLimit\": \"0\"");
    refused(409, "OVER_CREDIT_LIMIT", post(id(draft(zero, "", 1)), poster));
  }

  @Test
  void twoInvoicesPostedAtOnceAreCheckedOneAfterTheOther() throws Exception {
    long c = customer("Concurrent", ", \"creditLimit\": \"300\"");
    long a = id(draft(c, "", 2));
    long b = id(draft(c, "", 2));
    CountDownLatch start = new CountDownLatch(1);
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      List<Callable<Integer>> posts = List.of(a, b).stream().<Callable<Integer>>map(inv -> () -> {
        start.await();
        return post(inv, poster).statusCode();
      }).toList();
      List<Future<Integer>> results = posts.stream().map(pool::submit).toList();
      start.countDown();
      List<Integer> statuses = new java.util.ArrayList<>();
      for (Future<Integer> f : results) {
        statuses.add(f.get());
      }
      assertEquals(List.of(200, 409), statuses.stream().sorted().toList());
    } finally {
      pool.shutdownNow();
    }
  }

  // ---- the balance ----

  @Test
  void theBalanceShowsWhatIsOwedAgainstTheLimit() throws Exception {
    long c = customer("Balance", ", \"creditLimit\": \"1000\", \"paymentDays\": 20");
    JsonNode empty = ok(200, send("GET", BALANCE + c, null, poster));
    assertAmount("0", empty.get("balance"));
    assertAmount("1000", empty.get("available"));
    assertTrue(empty.get("oldestDueDate").isNull());
    assertEquals(20, empty.get("paymentDays").asLong());

    // one long overdue, one not due for years
    ok(200, post(id(draft(c, ", \"dueDate\": \"2026-11-20\"", 2)), poster));
    ok(200, post(id(draft(c, ", \"dueDate\": \"2099-01-01\"", 1)), poster)); // 114.98

    JsonNode b = ok(200, send("GET", BALANCE + c, null, poster));
    assertEquals("CAD", b.get("currency").asText());
    assertAmount("344.93", b.get("balance"));
    assertAmount("1000", b.get("creditLimit"));
    assertAmount("655.07", b.get("available"));
    assertTrue(LocalDate.now().isAfter(LocalDate.parse("2026-11-20")));
    assertAmount("229.95", b.get("overdue"));
    assertEquals("2026-11-20", b.get("oldestDueDate").asText());
    assertEquals(2, b.get("openEntries").asLong());

    // without a limit, nothing is available
    long none = customer("Balance without account", "");
    JsonNode n = ok(200, send("GET", BALANCE + none, null, poster));
    assertTrue(n.get("creditLimit").isNull());
    assertTrue(n.get("available").isNull());
    assertEquals(30, n.get("paymentDays").asLong());

    // the ledger's readers only; an unknown customer is 404
    assertEquals(403, send("GET", BALANCE + c, null, clerk).statusCode());
    assertEquals(404, send("GET", BALANCE + 999_999, null, poster).statusCode());
  }
}
