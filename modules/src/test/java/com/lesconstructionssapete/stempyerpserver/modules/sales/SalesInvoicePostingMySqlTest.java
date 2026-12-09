package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.sales.events.SalesInvoicePosted;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfFormats;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentPrint;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Posting a sales invoice (docs/ARCHITECTURE.md §28.5) against MySQL: the
 * gapless number, the locked invoice, the tax snapshots and the bill-to copy,
 * the base-currency journal entry (converted for a USD invoice), the event,
 * and every refusal rolling back with no number used.
 */
class SalesInvoicePostingMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final String DATE = "2026-11-15";
  private static final long CAD = 1, USD = 2, EUR = 3;

  static final List<SalesInvoicePosted> EVENTS = new CopyOnWriteArrayList<>();

  /** Records every SalesInvoicePosted, as a module after sales would see it. */
  static final class ListenerModule implements ERPModule {
    @Override
    public String name() {
      return "test-sales-listener";
    }

    @Override
    public void registerEntities(EntityRegistry entityRegistry) {
    }

    @Override
    public void registerEventHandlers(EventBus eventBus, ServiceRegistry serviceRegistry) {
      eventBus.subscribe(SalesInvoicePosted.class, (uow, event) -> EVENTS.add(event));
    }
  }

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin; // U1: ADMINISTRATOR of ACME (CAD)
  private static String clerk; // U2: drafts, but may not post

  private static long november;
  private static long quebec, ontario, american, european;
  private static long bolts, labour;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SalesInvoicePostingMySqlTest.class, AuthSettings.defaults(),
        SalesInvoicePostingMySqlTest::seed, List.of(new ListenerModule()));
    for (String u : List.of("U1", "U2")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    clerk = stack.login("U2", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());

    // the books: 2026, receivables, two revenue accounts, GST and QST payable (no HST account)
    november = ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\":\"2026-01-01\"}", admin)).get("periods")
        .get(10).get("id").asLong();
    long receivables = account("1200", "ASSET", ",\"manualPosting\":false");
    long sales = account("4000", "REVENUE", "");
    long labourRevenue = account("4100", "REVENUE", "");
    long gst = account("2310", "LIABILITY", ",\"manualPosting\":false");
    long qst = account("2320", "LIABILITY", ",\"manualPosting\":false");
    long hardware = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"HW\",\"description\":\"Hardware\"}", admin)));
    long labourCategory = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"LAB\",\"description\":\"Labour\"}", admin)));
    ok(201, send("POST", SalesModule.SETUP_PATH, """
        {"receivablesAccountId": %d, "revenueAccountId": %d, "gstAccountId": %d, "qstAccountId": %d,
         "categoryAccounts": [{"productCategoryId": %d, "revenueAccountId": %d}]}"""
        .formatted(receivables, sales, gst, qst, labourCategory, labourRevenue), admin));
    ok(201, send("POST", "/company/exchange-rates",
        "{\"currencyId\": %d, \"startingDate\": \"2026-01-01\", \"rate\": \"1.37\"}".formatted(USD), admin));

    quebec = customer("Quebec client", CAD, "CA", ",\"provinceCode\":\"QC\",\"postalCode\":\"H2X 1Y4\""
        + ",\"addressLine1\":\"1 rue Principale\",\"city\":\"Montreal\"");
    ontario = customer("Ontario client", CAD, "CA", ",\"provinceCode\":\"ON\",\"postalCode\":\"M5V 2T6\"");
    american = customer("US client", USD, "US", "");
    european = customer("EU client", EUR, "FR", "");
    bolts = product("BOLT", "Bolts", "100.0000", hardware);
    labour = product("LAB-H", "Labour hour", "50.0000", labourCategory);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(Statement st) throws SQLException {
    st.execute("INSERT INTO companies (id, code, is_enabled, base_currency_code, version, default_language, time_zone, created_at, updated_at, country_code) VALUES (1, 'ACME', TRUE, 'CAD', 0, 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA')");
    st.execute("INSERT INTO currencies (id, code, name, is_enabled, version, created_at, updated_at) VALUES (1, 'CAD', 'Canadian dollar', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()), "
        + "(2, 'USD', 'US dollar', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (3, 'EUR', 'Euro', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("INSERT INTO units_of_measure (id, code, description, version, created_at, updated_at, is_enabled) VALUES (1, 'UN', 'Unit', 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE)");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'U1', 'Admin', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 1, 'U2', 'Clerk', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES (1, 1, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP())");
    // each user is sales staff: their new invoices go to them (§33.11)
    st.execute("INSERT INTO sales_staff (company_id, code, name, user_id, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES "
        + "(1, 'S1', 'Staff 1', 1, 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (1, 'S2', 'Staff 2', 2, 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (11, 'SALES_CLERK', 'Clerk', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("""
        INSERT INTO role_permissions (role_id, permission) VALUES
          (11, 'sales.invoice.read'), (11, 'sales.invoice.create'), (11, 'sales.invoice.update')""");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at)
        SELECT 1, 1, id, UTC_TIMESTAMP() FROM roles WHERE code = 'ADMINISTRATOR'""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES (2, 1, 11, UTC_TIMESTAMP())");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static void refused(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static long account(String no, String type, String more) throws Exception {
    return id(ok(201, send("POST", "/gl/accounts", "{\"accountNo\":\"%s\",\"name\":\"Account %s\",\"accountType\":\"%s\"%s}"
        .formatted(no, no, type, more), admin)));
  }

  private static long customer(String name, long currency, String country, String more) throws Exception {
    return id(ok(201, send("POST", "/masterdata/customers", "{\"name\":\"%s\",\"currencyId\":%d,\"countryCode\":\"%s\"%s}"
        .formatted(name, currency, country, more), admin)));
  }

  private static long product(String no, String name, String price, long category) throws Exception {
    return id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "%s", "name": "%s", "unitAmount": "%s", "currencyId": 1, "unitOfMeasureId": 1,
         "productCategoryId": %d}""".formatted(no, name, price, category), admin)));
  }

  /** A draft for {@code customer}; {@code header} adds fields (with a leading comma). */
  private static long draft(long customer, String date, String header, String lines) throws Exception {
    return id(ok(201, send("POST", INVOICES, "{\"customerId\": %d, \"invoiceDate\": \"%s\"%s, \"lines\": [%s]}"
        .formatted(customer, date, header, lines), admin)));
  }

  /** The Quebec draft of these tests: 2 bolts (100.00) and 3 labour hours (50.00), 402.41 with taxes. */
  private static long quebecDraft() throws Exception {
    return draft(quebec, DATE, "", "{\"productId\": %d, \"quantity\": \"2\"}, {\"productId\": %d, \"quantity\": \"3\"}"
        .formatted(bolts, labour));
  }

  private static HttpResponse<String> post(long invoice, String body, String token) throws Exception {
    return send("POST", INVOICES + "/" + invoice + "/post", body, token);
  }

  /** The entry's lines as "accountNo D|C amount", sorted. */
  private static List<String> entryLines(long entryId) throws Exception {
    List<String> out = new ArrayList<>();
    for (JsonNode l : ok(200, send("GET", "/gl/journal-entries/" + entryId, null, admin)).get("lines")) {
      boolean debit = !l.get("debit").isNull() && new BigDecimal(l.get("debit").asText()).signum() != 0;
      out.add(l.get("accountNo").asText() + (debit ? " D " + l.get("debit").asText() : " C " + l.get("credit")
          .asText()));
    }
    return out.stream().sorted().toList();
  }

  private static long count(String sql) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, sql, rs -> rs.getLong(1)).orElseThrow());
  }

  private static void assertAmount(String expected, JsonNode value) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(value.asText())),
        "expected " + expected + ", was " + value);
  }

  // ---- posting ----

  @Test
  void aPostedInvoiceIsNumberedLockedAndInTheBooks() throws Exception {
    long id = quebecDraft();

    JsonNode inv = ok(200, post(id, "{\"version\": 0}", admin));

    assertEquals("POSTED", inv.get("status").asText());
    assertTrue(inv.get("invoiceNo").asText().matches("INV-\\d{6}"), inv.get("invoiceNo").asText());
    assertEquals(1, inv.get("version").asInt());
    assertAmount("1", inv.get("exchangeRate"));
    assertAmount("402.41", inv.get("total"));
    assertEquals("Quebec client", inv.get("billToName").asText());
    assertEquals("1 rue Principale", inv.get("billToAddressLine1").asText());
    assertEquals("QC", inv.get("billToProvinceCode").asText());
    assertEquals(1, inv.get("postedBy").asLong());
    assertFalse(inv.get("postedAt").isNull());
    assertEquals("[\"*\"]", inv.get("_meta").get("locked").toString());
    // what a posted invoice still offers: moving its lines to other sales staff (§33.11)
    assertEquals("[{\"name\":\"reassignSalesStaff\",\"confirm\":null}]", inv.get("_meta").get("actions").toString());
    assertEquals(1, inv.get("staffId").asLong()); // who posted it

    // the entry: receivables against sales, labour (its category's account), GST and QST payable
    long entry = inv.get("journalEntryId").asLong();
    assertEquals(List.of("1200 D 402.41", "2310 C 17.50", "2320 C 34.91", "4000 C 200.00", "4100 C 150.00"),
        entryLines(entry));
    JsonNode je = ok(200, send("GET", "/gl/journal-entries/" + entry, null, admin));
    assertEquals("sales.invoice", je.get("sourceType").asText());
    assertEquals(inv.get("invoiceNo").asText(), je.get("sourceNo").asText());
    assertEquals(id, je.get("sourceId").asLong());

    // each line's taxes per rate, frozen; the history says POSTED; the event went out
    assertEquals(4, count("SELECT COUNT(*) FROM sales_invoice_line_taxes t JOIN sales_invoice_lines l"
        + " ON l.id = t.line_id WHERE l.invoice_id = " + id));
    assertEquals("POSTED", ok(200, send("GET", INVOICES + "/" + id + "/history", null, admin)).get("data").get(0)
        .get("action").asText());
    SalesInvoicePosted event = EVENTS.stream().filter(e -> e.invoiceId() == id).findFirst().orElseThrow();
    assertEquals(inv.get("invoiceNo").asText(), event.invoiceNo());
    assertEquals(0, new BigDecimal("402.41").compareTo(event.baseTotal()));
    assertEquals(entry, event.journalEntryId());
  }

  @Test
  void aUsdInvoiceIsPostedInCadAtTheRateOfItsDate() throws Exception {
    long id = draft(american, DATE, ", \"placeOfSupply\": \"CA-QC\"",
        "{\"description\": \"Consulting\", \"quantity\": \"1\", \"unitPrice\": \"100\"}");

    JsonNode inv = ok(200, post(id, null, admin));

    // 100.00 USD + GST 5.00 + QST 9.98 = 114.98 USD; at 1.37: 137.00 + 6.85 + 13.6726 -> 157.52 CAD
    assertAmount("114.98", inv.get("total"));
    assertAmount("1.37", inv.get("exchangeRate"));
    assertEquals(List.of("1200 D 157.52", "2310 C 6.85", "2320 C 13.67", "4000 C 137.00"),
        entryLines(inv.get("journalEntryId").asLong()));
  }

  // ---- refusals ----

  @Test
  void aRefusedPostingChangesNothingAndUsesNoNumber() throws Exception {
    long ontarioDraft = draft(ontario, DATE, "", "{\"productId\": %d, \"quantity\": \"1\"}".formatted(bolts));
    long euroDraft = draft(european, DATE, ", \"placeOfSupply\": \"CA-QC\"",
        "{\"description\": \"Work\", \"quantity\": \"1\", \"unitPrice\": \"10\"}");
    long closedDraft = quebecDraft();

    HttpResponse<String> noHstAccount = post(ontarioDraft, null, admin);
    HttpResponse<String> noRate = post(euroDraft, null, admin);
    ok(200, send("POST", "/gl/periods/" + november + "/close", null, admin));
    HttpResponse<String> closed;
    try {
      closed = post(closedDraft, null, admin);
    } finally {
      ok(200, send("POST", "/gl/periods/" + november + "/reopen", null, admin));
    }

    refused(409, "SALES_SETUP_INCOMPLETE", noHstAccount);
    assertTrue(MySqlTestStack.json(noHstAccount).get("detail").asText().contains("hstAccountId"), noHstAccount.body());
    refused(409, "EXCHANGE_RATE_NOT_FOUND", noRate);
    refused(409, "PERIOD_CLOSED", closed); // after the number was taken: it rolled back with the rest
    for (long id : List.of(ontarioDraft, euroDraft, closedDraft)) {
      JsonNode still = ok(200, send("GET", INVOICES + "/" + id, null, admin));
      assertEquals("DRAFT", still.get("status").asText());
      assertTrue(still.get("invoiceNo").isNull());
      assertEquals(0, count("SELECT COUNT(*) FROM gl_journal_entries WHERE source_type = 'sales.invoice'"
          + " AND source_id = " + id));
    }

    // gapless: every number from INV-000001 up, none skipped, whatever the other tests posted
    ok(200, post(closedDraft, null, admin));
    List<String> numbers = uow.executeReadOnly(u -> Jdbc.queryList(u,
        "SELECT invoice_no FROM sales_invoices WHERE invoice_no IS NOT NULL ORDER BY invoice_no",
        rs -> rs.getString(1)));
    for (int i = 0; i < numbers.size(); i++) {
      assertEquals(String.format("INV-%06d", i + 1), numbers.get(i));
    }
  }

  @Test
  void whatADraftMayLackAnInvoiceMayNot() throws Exception {
    long noPlace = draft(american, DATE, "", "{\"description\": \"Work\", \"quantity\": \"1\", \"unitPrice\": \"10\"}");
    long beforeRates = draft(quebec, "1990-01-02", "",
        "{\"description\": \"Work\", \"quantity\": \"1\", \"unitPrice\": \"10\"}");
    long negative = draft(quebec, DATE, "",
        "{\"description\": \"Refund\", \"quantity\": \"1\", \"unitPrice\": \"-10\"}");

    HttpResponse<String> r = post(noPlace, null, admin);
    assertEquals(422, r.statusCode(), r.body());
    assertEquals("placeOfSupply", MySqlTestStack.json(r).get("errors").get(0).get("field").asText());
    assertEquals("PLACE_OF_SUPPLY_REQUIRED", MySqlTestStack.json(r).get("errors").get(0).get("code").asText());
    refused(409, "TAX_RULE_NOT_FOUND", post(beforeRates, null, admin));
    refused(409, "TOTAL_NOT_POSITIVE", post(negative, null, admin));
  }

  @Test
  void anInvoiceIsPostedOnceEvenWhenTwoPostItAtOnce() throws Exception {
    long id = quebecDraft();
    HttpResponse<String> stale = post(id, "{\"version\": 7}", admin);
    refused(409, "VERSION_CONFLICT", stale);
    // the invoice as it is now, whole, for the client's conflict dialog
    JsonNode current = MySqlTestStack.json(stale).get("current");
    assertEquals(0, current.get("version").asInt());
    assertEquals("DRAFT", current.get("status").asText());
    assertEquals(2, current.get("lines").size());
    ok(200, post(id, "{\"version\": 0}", admin));
    HttpResponse<String> again = post(id, null, admin);
    refused(409, "ALREADY_POSTED", again);
    assertEquals("POSTED", MySqlTestStack.json(again).get("current").get("status").asText());

    long racing = quebecDraft();
    CountDownLatch start = new CountDownLatch(1);
    Callable<Integer> attempt = () -> {
      start.await();
      return post(racing, null, admin).statusCode();
    };
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<Integer> a = pool.submit(attempt);
      Future<Integer> b = pool.submit(attempt);
      start.countDown();
      assertEquals(List.of(200, 409), List.of(a.get(), b.get()).stream().sorted().toList());
    } finally {
      pool.shutdownNow();
    }
    assertEquals(1, count("SELECT COUNT(*) FROM gl_journal_entries WHERE source_type = 'sales.invoice'"
        + " AND source_id = " + racing));
  }

  @Test
  void postingNeedsItsOwnPermissionAndIsOfferedOnDrafts() throws Exception {
    long id = quebecDraft();

    JsonNode forAdmin = ok(200, send("GET", INVOICES + "/" + id, null, admin)).get("_meta").get("actions");
    JsonNode forClerk = ok(200, send("GET", INVOICES + "/" + id, null, clerk)).get("_meta").get("actions");

    assertEquals("post", forAdmin.get(0).get("name").asText());
    // the total as an amount in the invoice's currency, not the stored 402.4100
    String confirm = forAdmin.get(0).get("confirm").asText();
    assertTrue(confirm.contains("402,41") && confirm.contains("$"), confirm); // French: a no-break space before $
    assertEquals("[]", forClerk.toString());
    refused(403, "PERMISSION_DENIED", post(id, null, clerk));
    assertEquals("DRAFT", ok(200, send("GET", INVOICES + "/" + id, null, admin)).get("status").asText());
  }

  // ---- on selected drafts (docs/ARCHITECTURE.md §23.15 B8) ----

  @Test
  void selectedDraftsArePostedEachOnItsOwnInTheOrderSent() throws Exception {
    long first = quebecDraft();
    long noPlace = draft(american, DATE, "", "{\"description\": \"Work\", \"quantity\": \"1\", \"unitPrice\": \"10\"}");
    long already = quebecDraft();
    ok(200, post(already, null, admin));
    long second = quebecDraft();

    JsonNode body = ok(200, send("POST", INVOICES + "/post/bulk",
        "{\"ids\": [%d, %d, %d, %d, 999999]}".formatted(second, noPlace, already, first), admin));

    JsonNode results = body.get("results");
    assertEquals(5, results.size());
    assertTrue(results.get(0).get("ok").asBoolean(), results.toString());
    assertEquals("PLACE_OF_SUPPLY_REQUIRED", results.get(1).get("error").get("errors").get(0).get("code").asText());
    assertEquals(422, results.get(1).get("error").get("status").asInt());
    assertEquals("ALREADY_POSTED", results.get(2).get("error").get("code").asText());
    assertTrue(results.get(3).get("ok").asBoolean(), results.toString());
    assertEquals("NOT_FOUND", results.get(4).get("error").get("code").asText());
    assertEquals(2, body.get("summary").get("ok").asInt());
    assertEquals(3, body.get("summary").get("failed").asInt());

    // posted in the order sent: "second" took the lower number; the refused one is still a draft
    String secondNo = ok(200, send("GET", INVOICES + "/" + second, null, admin)).get("invoiceNo").asText();
    String firstNo = ok(200, send("GET", INVOICES + "/" + first, null, admin)).get("invoiceNo").asText();
    assertTrue(secondNo.compareTo(firstNo) < 0, secondNo + " / " + firstNo);
    JsonNode still = ok(200, send("GET", INVOICES + "/" + noPlace, null, admin));
    assertEquals("DRAFT", still.get("status").asText());
    assertTrue(still.get("invoiceNo").isNull());
  }

  @Test
  void postingInBulkNeedsThePermissionAndIsDescribedInMeta() throws Exception {
    long id = quebecDraft();

    refused(403, "PERMISSION_DENIED", send("POST", INVOICES + "/post/bulk", "{\"ids\": [%d]}".formatted(id), clerk));
    assertEquals("DRAFT", ok(200, send("GET", INVOICES + "/" + id, null, admin)).get("status").asText());

    JsonNode post = null;
    for (JsonNode r : ok(200, send("GET", "/meta", null, admin)).get("resources")) {
      if (r.get("key").asText().equals("salesInvoice")) {
        post = r.get("actions").get(0);
      }
    }
    assertEquals("/sales/invoices/post/bulk", post.get("bulk").get("path").asText());
    assertTrue(post.get("bulk").get("confirm").asText().contains("{count}"));
  }

  // ---- drill-downs and Navigate (docs/ARCHITECTURE.md §23.15 C10 to C12) ----

  private static final com.fasterxml.jackson.databind.ObjectMapper LINK_JSON =
      com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory.newObjectMapper();

  /** A link value filled in as the client does: from the row, else the constant. */
  private static Object filled(JsonNode value, java.util.Map<String, Object> row) {
    if (value.has("row")) {
      return row.get(value.get("row").asText());
    }
    return LINK_JSON.convertValue(value.get("value"), Object.class);
  }

  /** The resource's entry in /meta. */
  private static JsonNode resourceMeta(String key) throws Exception {
    for (JsonNode r : ok(200, send("GET", "/meta", null, admin)).get("resources")) {
      if (r.get("key").asText().equals(key)) {
        return r;
      }
    }
    throw new AssertionError("no resource " + key);
  }

  @Test
  void anInvoicesNavigateListsTheEntriesItPostedReversalsIncluded() throws Exception {
    long id = quebecDraft();
    JsonNode inv = ok(200, post(id, null, admin));
    long entry = inv.get("journalEntryId").asLong();

    // the link /meta gives, filled in from the invoice as the client does, then run as a list query
    JsonNode navigate = resourceMeta("salesInvoice").get("navigate");
    assertEquals(1, navigate.size());
    assertEquals("Écritures de journal", navigate.get(0).get("label").asText());
    JsonNode link = navigate.get(0).get("link");
    assertEquals("glJournalEntry", link.get("list").asText());
    List<java.util.Map<String, Object>> conditions = new ArrayList<>();
    for (JsonNode c : link.get("where").get("and")) {
      conditions.add(java.util.Map.of("field", c.get("field").asText(), "op", c.get("op").asText(),
          "value", filled(c.get("value"), java.util.Map.of("id", id))));
    }
    String query = LINK_JSON.writeValueAsString(java.util.Map.of("where", java.util.Map.of("and", conditions)));
    JsonNode posted = ok(200, send("QUERY", "/gl/journal-entries", query, admin)).get("data");
    assertEquals(1, posted.size());
    assertEquals(entry, posted.get(0).get("id").asLong());

    // a reversal keeps its document: Navigate shows both
    ok(201, send("POST", "/gl/journal-entries/" + entry + "/reverse", "{\"postingDate\": \"" + DATE + "\"}", admin));
    assertEquals(2, ok(200, send("QUERY", "/gl/journal-entries", query, admin)).get("data").size());
  }

  @Test
  void anEntrysSourceNumberAndALedgerLineOpenTheInvoice() throws Exception {
    long id = quebecDraft();
    String number = ok(200, post(id, null, admin)).get("invoiceNo").asText();

    // the entry's sourceNo field opens the document whatever its type
    JsonNode sourceNo = null;
    for (JsonNode f : resourceMeta("glJournalEntry").get("fields")) {
      if (f.get("name").asText().equals("sourceNo")) {
        sourceNo = f.get("drillDown");
      }
    }
    // (inventory journals post entries too, §30.8)
    assertEquals("{\"record\":{\"by\":{\"row\":\"sourceType\"},\"resources\":{\"inventory.journal\":"
        + "\"inventoryJournal\",\"sales.invoice\":\"salesInvoice\",\"sales.credit-note\":\"salesInvoice\"}},"
        + "\"id\":{\"row\":\"sourceId\"}}", sourceNo.toString());

    // the receivables ledger: the invoice's line carries what the link reads
    JsonNode lines = ok(200, send("GET", "/gl/reports/account-ledger?accountNo=1200&from=2026-01-01&to=2026-12-31",
        null, admin)).get("lines");
    JsonNode line = null;
    for (JsonNode l : lines) {
      if (number.equals(l.get("sourceNo").asText())) {
        line = l;
      }
    }
    assertEquals("sales.invoice", line.get("sourceType").asText());
    assertEquals(id, line.get("sourceId").asLong());
  }

  // ---- printing (docs/ARCHITECTURE.md §29.4) ----

  /** The page an invoice prints, built directly (Chromium compresses a PDF's text, so a test reads the HTML). */
  private static DocumentPrint.Printed printPage(long invoice, Language language) {
    var print = new SalesInvoicePrintService(stack.services().get(DocumentEndpoints.class),
        Document.of(SalesInvoice.DEF).collection(SalesInvoice.LINES_REL), stack.services().get(CustomersApi.class),
        uow);
    var rc = new RequestContext("print-test", 1, 1, Set.of("sales.invoice.read", "masterdata.customer.read",
        "masterdata.currency.read", "masterdata.unitOfMeasure.read"), language);
    var company = new CompanyHeaders.Header("Acme inc.", null, List.of("10 rue du Port", "Montréal QC H2Y 1A1"),
        "514 555-0100", null, "123456789 RT0001", "1234567890 TQ0001");
    return print.print(rc, invoice, new DocumentPrint.Context(language, new PdfFormats(language),
        stack.services().get(Messages.class), stack.services().get(PdfPages.class), company, "Admin",
        Instant.parse("2026-11-20T15:00:00Z")));
  }

  @Test
  void aPostedInvoicePrintsWhatItFrozeAtPosting() throws Exception {
    long id = quebecDraft();
    String number = ok(200, post(id, "{}", admin)).get("invoiceNo").asText();

    DocumentPrint.Printed printed = printPage(id, Language.FR);
    PdfPages.Page page = printed.page();
    assertEquals("Facture " + number, printed.fileTitle());
    assertEquals("Facture " + number, page.title());
    assertEquals(null, page.watermark());
    assertEquals(List.of("10 rue du Port", "Montréal QC H2Y 1A1", "514 555-0100",
        "No de TPS/TVH 123456789 RT0001 · No de TVQ 1234567890 TQ0001"), page.companyLines());
    String details = page.details().toString();
    assertTrue(details.contains("Date de facture, value=15 novembre 2026") && details.contains("value=CAD"), details);
    String body = page.bodyHtml();
    // the bill-to copied at posting, the lines, each tax, the total in the invoice's currency
    for (String s : List.of("Quebec client", "1 rue Principale", "Montreal QC H2X 1Y4", "Bolts", "Labour hour",
        "100,00", "TPS", "TVQ", "402,41\u00a0$")) {
      assertTrue(body.contains(s), s + " in " + body);
    }
    assertFalse(body.contains("TVH"), "no HST in Quebec");

    PdfPages.Page english = printPage(id, Language.EN).page();
    assertEquals("Invoice " + number, english.title());
    assertTrue(english.bodyHtml().contains("$402.41"), english.bodyHtml());
  }

  @Test
  void aDiscountedInvoicePostsWhatIsLeftAndPrintsItsDiscounts() throws Exception {
    ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"POSTDISC\", \"name\": \"Loyal client\","
        + " \"kind\": \"DISCOUNT\"}", admin));
    // 200 - 10% = 180 and 150; the invoice's 10 spread 5.45 / 4.55 (§32.5)
    long id = draft(quebec, DATE, ", \"discountAmount\": \"10\", \"discountReasonCode\": \"POSTDISC\"",
        ("{\"productId\": %d, \"quantity\": \"2\", \"discountPercent\": \"10\", \"discountReasonCode\":"
            + " \"POSTDISC\"}, {\"productId\": %d, \"quantity\": \"3\"}").formatted(bolts, labour));
    JsonNode inv = ok(200, post(id, "{}", admin));
    assertEquals(List.of("1200 D 367.92", "2310 C 16.00", "2320 C 31.92", "4000 C 174.55", "4100 C 145.45"),
        entryLines(inv.get("journalEntryId").asLong()));

    String body = printPage(id, Language.FR).page().bodyHtml();
    for (String s : List.of("Remise 10 % : -25,45", "Remise : -4,55", "174,55", "367,92")) {
      assertTrue(body.contains(s), s + " in " + body);
    }
  }

  @Test
  void aDraftPrintsTheCustomersAddressUnderBrouillon() throws Exception {
    long id = quebecDraft();

    PdfPages.Page page = printPage(id, Language.FR).page();
    assertEquals("Facture (brouillon)", page.title());
    assertEquals("BROUILLON", page.watermark());
    assertTrue(page.bodyHtml().contains("1 rue Principale"), page.bodyHtml()); // the customer's, as it is now
  }

  @Test
  void anInvoicePrintsThroughItsRoute() throws Exception {
    long id = quebecDraft();
    // a draft prints too (with its watermark): no rules turn it down
    assertTrue(ok(200, send("GET", INVOICES + "/" + id, null, admin)).get("_meta").get("can").get("print")
        .asBoolean());
    String number = ok(200, post(id, "{}", admin)).get("invoiceNo").asText();
    JsonNode meta = ok(200, send("GET", "/meta", null, admin)).get("resources");
    for (JsonNode r : meta) {
      String key = r.get("key").asText();
      if (key.equals("salesInvoice") || key.equals("customer")) {
        assertEquals(key.equals("salesInvoice"), r.get("can").get("print").asBoolean(), key);
      }
    }
    assertEquals(422, send("GET", INVOICES + "/" + id + "/pdf?language=de", null, admin).statusCode());
    assertEquals(404, send("GET", INVOICES + "/999999/pdf", null, admin).statusCode());

    assumeGotenberg();

    HttpResponse<byte[]> pdf = stack.sendForBytes("GET", INVOICES + "/" + id + "/pdf", null, clerk);
    assertEquals(200, pdf.statusCode(), new String(pdf.body()));
    assertEquals("application/pdf", pdf.headers().firstValue("Content-Type").orElseThrow());
    String disposition = pdf.headers().firstValue("Content-Disposition").orElseThrow();
    assertTrue(disposition.startsWith("inline; filename=\"Facture " + number + ".pdf\""), disposition);
    assertTrue(new String(pdf.body(), 0, 5, java.nio.charset.StandardCharsets.ISO_8859_1).equals("%PDF-"));

    String english = stack.sendForBytes("GET", INVOICES + "/" + id + "/pdf?language=en&download=true", null, admin)
        .headers().firstValue("Content-Disposition").orElseThrow();
    assertTrue(english.startsWith("attachment; filename=\"Invoice " + number + ".pdf\""), english);
  }

  @Test
  void selectedInvoicesPrintAsOnePdfEachWithItsOwnPages() throws Exception {
    long first = quebecDraft();
    long second = quebecDraft();
    ok(200, post(second, null, admin));
    assumeGotenberg();

    HttpResponse<byte[]> pdf = stack.sendForBytes("POST", INVOICES + "/pdf/bulk",
        "{\"ids\": [%d, 999999, %d]}".formatted(second, first), clerk);

    assertEquals(200, pdf.statusCode(), new String(pdf.body()));
    assertEquals("application/pdf", pdf.headers().firstValue("Content-Type").orElseThrow());
    assertEquals("999999:NOT_FOUND", pdf.headers().firstValue("X-Skipped-Ids").orElseThrow());
    String disposition = pdf.headers().firstValue("Content-Disposition").orElseThrow();
    assertTrue(disposition.startsWith("inline; filename=\"Factures de vente "), disposition);
    // the posted invoice then the draft, each a page of its own (a short invoice is one page)
    try (var doc = org.apache.pdfbox.Loader.loadPDF(pdf.body())) {
      assertEquals(2, doc.getNumberOfPages());
      var text = new org.apache.pdfbox.text.PDFTextStripper();
      text.setStartPage(2);
      text.setEndPage(2);
      assertTrue(text.getText(doc).contains("BROUILLON"), "the draft is second");
    }
    assertEquals(404, send("POST", INVOICES + "/pdf/bulk", "{\"ids\": [999999]}", admin).statusCode());
  }

  /** The PDF tests need the dev Gotenberg (./dev deps up); skipped without it unless -Dtests.requirePdf=true. */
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
