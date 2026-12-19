package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindCompanyLanguageOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadBalancesAtOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadOpenAtOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadStatementOperation;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfFormats;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentPrint;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Customer statements and the ageing, step 7b2 (docs/ARCHITECTURE.md §33.15
 * step 7) against MySQL: a period's activity with its running balance and the
 * ageing at its end; the ageing rebuilt as of a day from the entries and the
 * applications in force then (an application made later, one undone later, a
 * payment reversed later but dated earlier); the customers with a balance;
 * the statement's page in the customer's language and its PDF routes;
 * refusals and permissions.
 */
class CustomerStatementsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final String PAYMENTS = SalesModule.PAYMENTS_PATH;
  private static final String LEDGER = SalesModule.LEDGER_PATH;
  private static final String STATEMENT = CustomerStatementController.STATEMENT_PATH;
  private static final String AGEING = CustomerStatementController.AGEING_PATH;
  /** Every application in force, none undone: the ledger as it is now. */
  private static final String FAR = "2099-12-31";
  private static final long ACME = 2;
  private static final long U1 = 2;
  private static final long U2 = 3;
  private static final long U3 = 4;

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin; // U1: ADMINISTRATOR
  private static String reader; // U2: reads the customer ledger only
  private static String outsider; // U3: reads customers, not the ledger

  private static long cad, unit, bolts, cheque;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(CustomerStatementsMySqlTest.class, AuthSettings.defaults(),
        CustomerStatementsMySqlTest::seed);
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    outsider = stack.login("U3", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());
    cad = stack.idOf("currencies", ACME, "CAD");
    unit = stack.idOf("units_of_measure", ACME, "UN");
    cheque = stack.idOf("payment_methods", ACME, "CHEQUE");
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
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Reader", ACME).user(U3, "U3", "Outsider", ACME);
    seed.member(U1, ACME).member(U2, ACME).member(U3, ACME);
    seed.role(ACME, 11, "READER", List.of("sales.customerLedger.read"));
    seed.role(ACME, 12, "OUTSIDER", List.of("masterdata.customer.read", "sales.invoice.read"));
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

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static void assertAmount(String expected, JsonNode value) {
    assertTrue(value != null && !value.isNull(), "expected " + expected + ", was null");
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(value.asText())),
        "expected " + expected + ", was " + value);
  }

  private static long customer(String name, String language) throws Exception {
    return id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "%s", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4",
         "addressLine1": "12 rue %s", "city": "Montréal", "creditLimit": "100000"%s}"""
        .formatted(name, cad, name, language == null ? "" : ", \"language\": \"" + language + "\""), admin)));
  }

  /** A posted invoice of {@code quantity} bolts (114.98 each with Quebec taxes): its ledger entry. */
  private static long invoice(long customer, int quantity, String date, String due) throws Exception {
    long draft = id(ok(201, send("POST", INVOICES, """
        {"customerId": %d, "invoiceDate": "%s", "dueDate": "%s", "lines": [{"productId": %d, "quantity": "%d"}]}"""
        .formatted(customer, date, due, bolts, quantity), admin)));
    ok(200, send("POST", INVOICES + "/" + draft + "/post", null, admin));
    return entryOf("SALES_INVOICE", draft);
  }

  /** A payment by cheque; {@code applications} null: the oldest due date first. Answers the payment. */
  private static JsonNode pay(long customer, String date, String amount, String applications) throws Exception {
    return ok(201, send("POST", PAYMENTS, """
        {"customerId": %d, "paymentDate": "%s", "paymentMethodId": %d, "amount": "%s"%s}"""
        .formatted(customer, date, cheque, amount,
            applications == null ? "" : ", \"applications\": " + applications), admin));
  }

  private static long entryOf(String sourceType, long sourceId) throws Exception {
    JsonNode rows = ok(200, send("QUERY", LEDGER, """
        {"where": {"and": [{"field": "sourceType", "op": "equals", "value": "%s"},
                           {"field": "sourceId", "op": "equals", "value": %d}]},
         "sort": [{"field": "id", "dir": "asc"}]}""".formatted(sourceType, sourceId), admin)).get("data");
    return id(rows.get(0));
  }

  private static JsonNode statement(long customer, String from, String to) throws Exception {
    return ok(200, send("GET", STATEMENT + "?customerId=" + customer + (from == null ? "" : "&from=" + from)
        + "&to=" + to, null, admin));
  }

  private static JsonNode ageing(String asOf, Long customer) throws Exception {
    return ok(200, send("GET", AGEING + "?asOf=" + asOf + (customer == null ? "" : "&customerId=" + customer),
        null, admin));
  }

  /** The ageing row of a customer, or null when they had nothing open that day. */
  private static JsonNode rowOf(JsonNode ageing, long customer) {
    for (JsonNode r : ageing.get("rows")) {
      if (r.get("customerId").asLong() == customer) {
        return r.get("buckets");
      }
    }
    return null;
  }

  private static void assertBuckets(JsonNode b, String current, String d1, String d31, String d61, String over,
      String total) {
    assertAmount(current, b.get("current"));
    assertAmount(d1, b.get("days1To30"));
    assertAmount(d31, b.get("days31To60"));
    assertAmount(d61, b.get("days61To90"));
    assertAmount(over, b.get("over90"));
    assertAmount(total, b.get("total"));
  }

  private static void workDate(String date) throws Exception {
    ok(200, send("PATCH", "/auth/me", "{\"workDate\": " + (date == null ? "null" : "\"" + date + "\"") + "}",
        admin));
  }

  /** The service as the module builds it, to read a statement's page (Chromium compresses a PDF's text). */
  private static CustomerStatementService service() {
    var repo = new CustomerLedgerRepository();
    var services = stack.services();
    return new CustomerStatementService(uow, services.get(PermissionChecker.class), services.get(CustomersApi.class),
        services.get(CompanyApi.class), services.get(Messages.class), new LoadStatementOperation(repo),
        new LoadOpenAtOperation(repo), new LoadBalancesAtOperation(repo), new FindCompanyLanguageOperation(repo));
  }

  private static RequestContext rc() {
    return new RequestContext("statement-test", U1, ACME, Set.of("sales.customerLedger.read"), Language.FR);
  }

  // ---- the statement ----

  @Test
  void aStatementShowsThePeriodsEntriesWithARunningBalanceAndTheAgeingAtItsEnd() throws Exception {
    long c = customer("Statement", null);
    invoice(c, 1, "2026-09-01", "2026-09-30"); // 114.98, paid in October
    invoice(c, 2, "2026-10-15", "2026-11-14"); // 229.95
    pay(c, "2026-10-20", "114.98", null); // settles the September invoice
    long november = invoice(c, 1, "2026-11-20", "2026-12-20"); // 114.98
    JsonNode credit = pay(c, "2026-11-25", "50.00", "[]"); // left open: a credit on the account
    invoice(c, 1, "2026-12-02", "2027-01-01"); // after the period: not on it

    JsonNode s = statement(c, "2026-11-01", "2026-11-30");

    assertEquals("2026-11-01", s.get("from").asText());
    assertEquals("CAD", s.get("currency").asText());
    assertEquals("fr", s.get("language").asText()); // no language of their own: the company's
    assertAmount("229.95", s.get("opening")); // 114.98 + 229.95 - 114.98 before November
    JsonNode lines = s.get("lines");
    assertEquals(2, lines.size(), lines.toString());
    JsonNode first = lines.get(0);
    assertEquals(november, first.get("entryId").asLong());
    assertEquals("2026-11-20", first.get("entryDate").asText());
    assertEquals("INVOICE", first.get("entryType").asText());
    assertTrue(first.get("description").asText().startsWith("Facture INV-"), first.toString());
    assertEquals("2026-12-20", first.get("dueDate").asText());
    assertAmount("114.98", first.get("charge"));
    assertTrue(first.get("credit").isNull());
    assertAmount("344.93", first.get("balance"));
    JsonNode second = lines.get(1);
    assertEquals("PAYMENT", second.get("entryType").asText());
    assertEquals("Paiement " + credit.get("paymentNo").asText(), second.get("description").asText());
    assertTrue(second.get("dueDate").isNull());
    assertAmount("50.00", second.get("credit"));
    assertAmount("294.93", second.get("balance"));
    assertAmount("294.93", s.get("closing"));
    assertAmount("114.98", s.get("totals").get("charges"));
    assertAmount("50.00", s.get("totals").get("credits"));
    // at November 30: the October invoice 16 days late, less the credit of the 25th (5 days); November's not due
    assertBuckets(s.get("ageing"), "114.98", "179.95", "0", "0", "0", "294.93");

    // from left out: the first of the month of "to"
    assertEquals("2026-11-01", ok(200, send("GET", STATEMENT + "?customerId=" + c + "&to=2026-11-30", null, admin))
        .get("from").asText());
    // a period with nothing in it closes where it opened
    JsonNode quiet = statement(c, "2026-08-01", "2026-08-31");
    assertAmount("0", quiet.get("opening"));
    assertEquals(0, quiet.get("lines").size());
    assertAmount("0", quiet.get("closing"));
  }

  @Test
  void aReversedPaymentAndItsReversalBothShowOnTheStatement() throws Exception {
    long c = customer("Bounced", null);
    invoice(c, 1, "2026-10-01", "2026-10-31");
    JsonNode payment = pay(c, "2026-10-10", "114.98", null);
    ok(200, send("POST", PAYMENTS + "/" + id(payment) + "/reverse",
        "{\"reversalDate\": \"2026-11-05\", \"reason\": \"NSF\"}", admin));

    JsonNode lines = statement(c, "2026-10-01", "2026-11-30").get("lines");

    assertEquals(3, lines.size(), lines.toString());
    assertEquals("PAYMENT", lines.get(1).get("entryType").asText());
    assertEquals("PAYMENT_REVERSAL", lines.get(2).get("entryType").asText());
    String no = payment.get("paymentNo").asText();
    assertEquals(no, lines.get(2).get("sourceNo").asText()); // the reversal names the payment it takes back
    assertEquals("Contrepassation de paiement " + no, lines.get(2).get("description").asText());
    assertAmount("114.98", lines.get(2).get("charge"));
    assertAmount("114.98", lines.get(2).get("balance"));
  }

  // ---- the ageing, as of a day ----

  @Test
  void theAgeingIsRebuiltAsOfItsDayFromTheApplicationsInForceThen() throws Exception {
    long c = customer("AsOf", null);
    long september = invoice(c, 1, "2026-09-01", "2026-09-30");
    long october = invoice(c, 2, "2026-10-15", "2026-11-14");
    JsonNode paid = pay(c, "2026-10-20", "114.98", null); // settles September's on October 20
    long credit = pay(c, "2026-11-25", "50.00", "[]").get("ledgerEntryId").asLong();

    // applied on December 5: still open at November's end
    workDate("2026-12-05");
    try {
      ok(200, send("POST", LEDGER + "/" + credit + "/apply", null, admin));
    } finally {
      workDate(null);
    }
    assertBuckets(rowOf(ageing("2026-11-30", c), c), "0", "179.95", "0", "0", "0", "179.95");
    assertBuckets(rowOf(ageing("2026-12-05", c), c), "0", "179.95", "0", "0", "0", "179.95"); // 21 days late

    // before the payment of October 20, September's invoice was owed, 19 days late on the 19th
    assertBuckets(rowOf(ageing("2026-10-19", c), c), "229.95", "114.98", "0", "0", "0", "344.93");
    // and before anything was posted, nothing
    assertNull(rowOf(ageing("2026-08-31", c), c));

    // undoing the October payment today leaves the past as it was: it was applied then
    ok(200, send("POST", LEDGER + "/" + paid.get("ledgerEntryId").asLong() + "/unapply", null, admin));
    assertBuckets(rowOf(ageing("2026-11-30", c), c), "0", "179.95", "0", "0", "0", "179.95");
    // now September's is open again, and the payment a credit
    JsonNode now = rowOf(ageing(FAR, c), c);
    assertAmount("179.95", now.get("total"));
    assertAmount("179.95", now.get("over90")); // everything is long past due in 2099
    assertOpenAsNow(c, september, october);
  }

  @Test
  void aPaymentReversedLaterCountsAsReversedFromItsReversalDate() throws Exception {
    long c = customer("Reversed", null);
    invoice(c, 1, "2026-10-01", "2026-10-31");
    JsonNode payment = pay(c, "2026-10-10", "114.98", null);
    // made today, dated November 5
    ok(200, send("POST", PAYMENTS + "/" + id(payment) + "/reverse",
        "{\"reversalDate\": \"2026-11-05\", \"reason\": \"NSF\"}", admin));

    // paid on October 20: nothing open
    assertNull(rowOf(ageing("2026-10-20", c), c));
    // owed again from November 5, once (not twice): 10 days late on the 10th
    assertBuckets(rowOf(ageing("2026-11-10", c), c), "0", "114.98", "0", "0", "0", "114.98");
    assertOpenAsNow(c);
  }

  /** As of a far day, every entry is open by what its openAmount says now. */
  private static void assertOpenAsNow(long customer, long... alsoOpen) throws Exception {
    JsonNode rows = ok(200, send("QUERY", LEDGER, """
        {"where": {"field": "customerId", "op": "equals", "value": %d}}""".formatted(customer), admin))
        .get("data");
    Map<Long, BigDecimal> now = new HashMap<>();
    rows.forEach(r -> {
      BigDecimal open = new BigDecimal(r.get("openAmount").asText());
      if (open.signum() != 0) {
        now.put(r.get("id").asLong(), open);
      }
    });
    Map<Long, BigDecimal> rebuilt = new HashMap<>();
    uow.executeReadOnly(u -> {
      new CustomerLedgerRepository().openAt(u, ACME, customer, LocalDate.parse(FAR),
          LocalDate.parse(FAR).plusDays(1).atStartOfDay()).forEach(o -> rebuilt.put(o.entryId(), o.open()));
      return null;
    });
    assertEquals(now.keySet(), rebuilt.keySet());
    now.forEach((id, open) -> assertEquals(0, open.compareTo(rebuilt.get(id)), "entry " + id));
    for (long id : alsoOpen) {
      assertTrue(now.containsKey(id), "entry " + id + " open");
    }
  }

  @Test
  void theAgeingListsEveryCustomerWithSomethingOpenAndTotalsThem() throws Exception {
    long a = customer("TotalsA", null);
    long b = customer("TotalsB", null);
    long settled = customer("TotalsSettled", null);
    invoice(a, 1, "2026-06-01", "2026-06-30"); // 153 days late on Nov 30
    invoice(b, 2, "2026-11-01", "2026-12-01");
    invoice(settled, 1, "2026-11-01", "2026-11-30");
    pay(settled, "2026-11-02", "114.98", null);

    JsonNode all = ageing("2026-11-30", null);

    assertEquals("2026-11-30", all.get("asOf").asText());
    assertBuckets(rowOf(all, a), "0", "0", "0", "0", "114.98", "114.98");
    assertBuckets(rowOf(all, b), "229.95", "0", "0", "0", "0", "229.95");
    assertNull(rowOf(all, settled));
    // the totals are the rows added up
    BigDecimal total = BigDecimal.ZERO;
    for (JsonNode r : all.get("rows")) {
      total = total.add(new BigDecimal(r.get("buckets").get("total").asText()));
      assertFalse(r.get("customerName").asText().isBlank());
    }
    assertAmount(total.toPlainString(), all.get("totals").get("total"));
    // the export takes the same answer
    assertEquals(200, stack.sendForBytes("GET", AGEING + "/export?format=xlsx&asOf=2026-11-30", null, reader)
        .statusCode());
    assertEquals(200, stack.sendForBytes("GET", STATEMENT + "/export?format=csv&customerId=" + a
        + "&from=2026-06-01&to=2026-11-30", null, reader).statusCode());
  }

  // ---- printing ----

  @Test
  void theStatementPrintsInTheCustomersLanguage() throws Exception {
    long c = customer("English", "en");
    invoice(c, 1, "2026-11-03", "2026-12-03");

    CustomerStatementService service = service();
    RequestContext rc = rc();
    var printables = service.printables(rc, List.of(c, 999_999L), LocalDate.parse("2026-11-01"),
        LocalDate.parse("2026-11-30"), null);
    assertEquals(1, printables.size()); // no such customer: left out
    assertEquals(Language.EN, printables.get(0).language());

    var company = new CompanyHeaders.Header("Acme inc.", null, List.of("10 rue du Port", "Montréal QC H2Y 1A1"),
        "514 555-0100", null, "123456789 RT0001", "1234567890 TQ0001");
    var context = new DocumentPrint.Context(Language.EN, new PdfFormats(Language.EN),
        stack.services().get(Messages.class), stack.services().get(PdfPages.class), company, "Admin",
        Instant.parse("2026-12-01T15:00:00Z"));
    DocumentPrint.Printed printed = printables.get(0).page().apply(context);
    PdfPages.Page page = printed.page();
    assertEquals("Statement of account", page.title());
    assertTrue(printed.fileTitle().startsWith("Statement of account ") && printed.fileTitle().endsWith(
        " 2026-11-30"), printed.fileTitle());
    String details = page.details().toString();
    assertTrue(details.contains("English") && details.contains("November 1, 2026 - November 30, 2026"), details);
    String body = page.bodyHtml();
    assertTrue(body.contains("12 rue English"), body);
    assertTrue(body.contains("Invoice INV-"), body);
    assertTrue(body.contains("Opening balance") && body.contains("Amount due") && body.contains("$114.98"), body);
    assertTrue(body.contains("Not yet due") && body.contains("Over 90 days"), body);

    // asked in French, it prints in French
    var french = service.printables(rc, List.of(c), null, LocalDate.parse("2026-11-30"), Language.FR).get(0);
    assertEquals(Language.FR, french.language());
  }

  @Test
  void theCustomersWithABalanceArePrintedThirtyAtATime() throws Exception {
    long owing = customer("Owing", null);
    long settled = customer("Settled", null);
    long credit = customer("InCredit", null);
    invoice(owing, 1, "2026-11-03", "2026-12-03");
    invoice(settled, 1, "2026-11-03", "2026-12-03");
    pay(settled, "2026-11-04", "114.98", null);
    pay(credit, "2026-11-04", "10.00", "[]");

    var all = service().withBalance(rc(), LocalDate.parse("2026-11-30"), 0, 1000).customerIds();
    assertTrue(all.contains(owing) && all.contains(credit), all.toString()); // a credit is a balance too
    assertFalse(all.contains(settled));
    var page = service().withBalance(rc(), LocalDate.parse("2026-11-30"), 0, 1);
    assertEquals(1, page.customerIds().size());
    assertTrue(page.more());
    var last = service().withBalance(rc(), LocalDate.parse("2026-11-30"), all.size() - 1, 1);
    assertFalse(last.more());
  }

  @Test
  void statementPdfRoutes() throws Exception {
    long c = customer("Printed", null);
    invoice(c, 1, "2026-11-03", "2026-12-03");
    assertEquals(404, send("GET", STATEMENT + "/pdf?customerId=999999&to=2026-11-30", null, admin).statusCode());
    assertEquals(422, send("GET", STATEMENT + "/pdf?customerId=" + c + "&to=2026-11-30&language=de", null, admin)
        .statusCode());
    assertEquals(422, send("POST", STATEMENT + "/pdf/bulk", "{\"ids\": [], \"to\": \"2026-11-30\"}", admin)
        .statusCode());
    assertEquals(422, send("POST", STATEMENT + "/pdf/bulk", "{\"to\": \"30/11/2026\"}", admin).statusCode());
    assertEquals(403, send("GET", STATEMENT + "/pdf?customerId=" + c + "&to=2026-11-30", null, outsider)
        .statusCode());
    assumeGotenberg();

    HttpResponse<byte[]> pdf = stack.sendForBytes("GET", STATEMENT + "/pdf?customerId=" + c
        + "&from=2026-11-01&to=2026-11-30", null, reader);
    assertEquals(200, pdf.statusCode(), new String(pdf.body()));
    assertEquals("application/pdf", pdf.headers().firstValue("Content-Type").orElseThrow());
    String disposition = pdf.headers().firstValue("Content-Disposition").orElseThrow();
    assertTrue(disposition.startsWith("inline; filename=\"Relev"), disposition);
    try (var doc = org.apache.pdfbox.Loader.loadPDF(pdf.body())) {
      String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
      assertTrue(text.contains("Relevé de compte") && text.contains("Montant dû"), text);
    }

    // selected customers, one missing: left out and named
    long other = customer("PrintedToo", "en");
    invoice(other, 1, "2026-11-03", "2026-12-03");
    HttpResponse<byte[]> two = stack.sendForBytes("POST", STATEMENT + "/pdf/bulk",
        "{\"ids\": [%d, 999999, %d], \"from\": \"2026-11-01\", \"to\": \"2026-11-30\"}".formatted(c, other), reader);
    assertEquals(200, two.statusCode(), new String(two.body()));
    assertEquals("999999:NOT_FOUND", two.headers().firstValue("X-Skipped-Ids").orElseThrow());
    try (var doc = org.apache.pdfbox.Loader.loadPDF(two.body())) {
      assertEquals(2, doc.getNumberOfPages()); // each on its own page, in its customer's language
      String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
      assertTrue(text.contains("Relevé de compte") && text.contains("Statement of account"), text);
    }
    // every customer with a balance, from an offset
    HttpResponse<byte[]> owing = stack.sendForBytes("POST", STATEMENT + "/pdf/bulk",
        "{\"to\": \"2026-11-30\"}", reader);
    assertEquals(200, owing.statusCode(), new String(owing.body()));
    assertTrue(owing.headers().firstValue("Content-Disposition").orElseThrow().contains("Relev"));
    assertEquals(404, send("POST", STATEMENT + "/pdf/bulk", "{\"to\": \"2026-11-30\", \"offset\": 100000}",
        reader).statusCode());
  }

  // ---- refusals and permissions ----

  @Test
  void refusalsAndPermissions() throws Exception {
    long c = customer("Refused", null);
    assertEquals(404, send("GET", STATEMENT + "?customerId=999999&to=2026-11-30", null, admin).statusCode());
    HttpResponse<String> before = send("GET", STATEMENT + "?customerId=" + c + "&from=2026-11-30&to=2026-11-01",
        null, admin);
    assertEquals(422, before.statusCode(), before.body());
    assertTrue(before.body().contains("BEFORE_FROM"), before.body());

    // the ledger's readers see both; others don't
    assertEquals(200, send("GET", STATEMENT + "?customerId=" + c + "&to=2026-11-30", null, reader).statusCode());
    assertEquals(200, send("GET", AGEING + "?asOf=2026-11-30", null, reader).statusCode());
    assertEquals(403, send("GET", STATEMENT + "?customerId=" + c + "&to=2026-11-30", null, outsider).statusCode());
    assertEquals(403, send("GET", AGEING + "?asOf=2026-11-30", null, outsider).statusCode());

    // in /meta for the reader, the ageing's rows open the statement up to its own day
    JsonNode meta = ok(200, send("GET", "/meta", null, reader));
    JsonNode ageing = null;
    for (JsonNode r : meta.get("reports")) {
      if ("salesAgeing".equals(r.get("key").asText())) {
        ageing = r;
      }
    }
    assertTrue(ageing != null, "salesAgeing in /meta");
    assertTrue(ageing.toString().contains("salesCustomerStatement") && ageing.toString().contains("asOf"),
        ageing.toString());
    assertFalse(ok(200, send("GET", "/meta", null, outsider)).get("reports").toString().contains("salesAgeing"));
  }

  /**
   * The PDF tests need the dev Gotenberg (./dev deps up); skipped without it
   * unless -Dtests.requirePdf=true.
   */
  private static void assumeGotenberg() {
    String url = System.getenv().getOrDefault("PDF_URL", "http://127.0.0.1:3000");
    boolean up;
    try {
      up = java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(
          java.net.URI.create(url + "/health")).timeout(java.time.Duration.ofSeconds(3)).build(),
          HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
    } catch (java.io.IOException | InterruptedException e) {
      up = false;
    }
    if (!up && Boolean.getBoolean("tests.requirePdf")) {
      throw new IllegalStateException("Gotenberg is required (tests.requirePdf) but not reachable at " + url);
    }
    org.junit.jupiter.api.Assumptions.assumeTrue(up, "Gotenberg not reachable at " + url);
  }
}
