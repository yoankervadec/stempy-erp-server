package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;

/**
 * Sales figures in the base currency, FactBoxes and the sales KPI
 * (docs/ARCHITECTURE.md §23.15 D16) against the real schema: base amounts
 * written at posting (and by V26 for invoices posted before it), a
 * customer's statistics across currencies and years, the period's, the
 * FactBoxes as /meta gives them run as the client does, the KPI on /home.
 *
 * The books: a US customer invoiced 100 USD this year (credited 40) and
 * 50 USD last year, at 1.37; a Quebec customer invoiced 200 CAD this year;
 * the US customer has a draft.
 */
class SalesStatisticsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();

  private static MySqlTestStack stack;
  private static String admin; // U1: ADMINISTRATOR
  private static String viewer; // U2: customers only
  private static LocalDate today;
  private static long american, quebec;
  private static long usInvoice, usCredit, cadInvoice, usLastYear;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SalesStatisticsMySqlTest.class, AuthSettings.defaults(),
        SalesStatisticsMySqlTest::seed);
    for (String u : List.of("U1", "U2")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    viewer = stack.login("U2", PASSWORD);
    today = LocalDate.now(ZoneId.of("America/Toronto"));
    int year = today.getYear();

    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\":\"" + LocalDate.of(year - 1, 1, 1) + "\"}", admin));
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\":\"" + LocalDate.of(year, 1, 1) + "\"}", admin));
    long receivables = account("1200", "ASSET", ",\"manualPosting\":false");
    long revenue = account("4000", "REVENUE", "");
    long gst = account("2310", "LIABILITY", ",\"manualPosting\":false");
    long qst = account("2320", "LIABILITY", ",\"manualPosting\":false");
    ok(201, send("POST", SalesModule.SETUP_PATH, """
        {"receivablesAccountId": %d, "revenueAccountId": %d, "gstAccountId": %d, "qstAccountId": %d}"""
        .formatted(receivables, revenue, gst, qst), admin));
    ok(201, send("POST", "/company/exchange-rates",
        "{\"currencyId\": 2, \"startingDate\": \"" + LocalDate.of(year - 1, 1, 1) + "\", \"rate\": \"1.37\"}", admin));
    american = ok(201, send("POST", "/masterdata/customers",
        "{\"name\": \"US client\", \"currencyId\": 2, \"countryCode\": \"US\"}", admin)).get("id").asLong();
    quebec = ok(201, send("POST", "/masterdata/customers", """
        {"name": "Quebec client", "currencyId": 1, "countryCode": "CA", "provinceCode": "QC",
         "postalCode": "H2X 1Y4"}""", admin)).get("id").asLong();

    usInvoice = posted(draft(american, today, "100", ""));
    usCredit = posted(draft(american, today, "40", ", \"kind\": \"CREDIT_NOTE\", \"creditedInvoiceId\": " + usInvoice));
    cadInvoice = posted(draft(quebec, today, "200", ""));
    usLastYear = posted(draft(american, LocalDate.of(year - 1, 6, 15), "50", ""));
    draft(american, today, "10", "");
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(Statement st) throws SQLException {
    st.execute("INSERT INTO companies (id, code, is_enabled, base_currency_code) VALUES (1, 'ACME', TRUE, 'CAD')");
    st.execute("INSERT INTO currencies (id, code, name, is_enabled) VALUES (1, 'CAD', 'Canadian dollar', TRUE), "
        + "(2, 'USD', 'US dollar', TRUE)");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by) VALUES
          (1, 1, 'U1', 'Admin', 1, 1), (2, 1, 'U2', 'Viewer', 1, 1)""");
    st.execute("INSERT INTO user_companies (user_id, company_id) VALUES (1, 1), (2, 1)");
    // each user is sales staff: their new invoices go to them (§33.11)
    st.execute("INSERT INTO sales_staff (company_id, code, name, user_id, created_by, updated_by) VALUES "
        + "(1, 'S1', 'Staff 1', 1, 1, 1), (1, 'S2', 'Staff 2', 2, 1, 1)");
    st.execute("INSERT INTO roles (id, code, name) VALUES (12, 'VIEWER', 'Viewer')");
    st.execute("INSERT INTO role_permissions (role_id, permission) VALUES (12, 'masterdata.customer.read')");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id)
        SELECT 1, 1, id FROM roles WHERE code = 'ADMINISTRATOR'""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id) VALUES (2, 1, 12)");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static long account(String no, String type, String more) throws Exception {
    return ok(201, send("POST", "/gl/accounts", "{\"accountNo\":\"%s\",\"name\":\"Account %s\",\"accountType\":\"%s\"%s}"
        .formatted(no, no, type, more), admin)).get("id").asLong();
  }

  /** A one-line draft (taxed in Quebec) for {@code price}; {@code more} adds header fields. */
  private static long draft(long customer, LocalDate date, String price, String more) throws Exception {
    return ok(201, send("POST", INVOICES, """
        {"customerId": %d, "invoiceDate": "%s", "placeOfSupply": "CA-QC"%s,
         "lines": [{"description": "Work", "quantity": "1", "unitPrice": "%s"}]}"""
        .formatted(customer, date, more, price), admin)).get("id").asLong();
  }

  private static long posted(long id) throws Exception {
    ok(200, send("POST", INVOICES + "/" + id + "/post", null, admin));
    return id;
  }

  private static void assertAmount(String expected, JsonNode value) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(value.asText())),
        "expected " + expected + ", was " + value);
  }

  private static void assertAmount(String expected, BigDecimal value) {
    assertEquals(0, new BigDecimal(expected).compareTo(value), "expected " + expected + ", was " + value);
  }

  /** base_subtotal, base_total, and the receivables line of the document's entry. */
  private static BigDecimal[] baseAmounts(long id) throws SQLException {
    try (Connection c = stack.dataSource().getConnection(); PreparedStatement ps = c.prepareStatement("""
        SELECT i.base_subtotal, i.base_total, l.debit + l.credit
        FROM sales_invoices i
        JOIN gl_journal_lines l ON l.entry_id = i.journal_entry_id
        JOIN gl_accounts a ON a.id = l.account_id AND a.account_no = '1200'
        WHERE i.id = ?""")) {
      ps.setLong(1, id);
      try (ResultSet rs = ps.executeQuery()) {
        assertTrue(rs.next());
        return new BigDecimal[] { rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3) };
      }
    }
  }

  private static JsonNode resourceMeta(String key) throws Exception {
    return resourceMeta(key, admin);
  }

  private static JsonNode resourceMeta(String key, String token) throws Exception {
    for (JsonNode r : ok(200, send("GET", "/meta", null, token)).get("resources")) {
      if (r.get("key").asText().equals(key)) {
        return r;
      }
    }
    throw new AssertionError("no resource " + key);
  }

  private static JsonNode report(String key) throws Exception {
    for (JsonNode r : ok(200, send("GET", "/meta", null, admin)).get("reports")) {
      if (r.get("key").asText().equals(key)) {
        return r;
      }
    }
    throw new AssertionError("no report " + key);
  }

  /** A link value filled in as the client does: from the record, else the constant. */
  private static Object filled(JsonNode value, Map<String, Object> record) {
    return value.has("row") ? record.get(value.get("row").asText())
        : JSON.convertValue(value.get("value"), Object.class);
  }

  /** Runs a report link: GET its path with the parameters filled in. */
  private static JsonNode runReport(JsonNode link, Map<String, Object> record) throws Exception {
    StringBuilder query = new StringBuilder();
    for (Iterator<Map.Entry<String, JsonNode>> it = link.get("params").fields(); it.hasNext();) {
      Map.Entry<String, JsonNode> p = it.next();
      query.append(query.isEmpty() ? "?" : "&").append(p.getKey()).append('=')
          .append(URLEncoder.encode(String.valueOf(filled(p.getValue(), record)), StandardCharsets.UTF_8));
    }
    return ok(200, send("GET", report(link.get("report").asText()).get("path").asText() + query, null, admin));
  }

  // ---- tests ----

  @Test
  void postingWritesTheBaseAmountsTheEntryHas() throws Exception {
    // 100 USD at 1.37: revenue 137.00, with GST and QST 157.52 in receivables
    BigDecimal[] invoice = baseAmounts(usInvoice);
    assertAmount("137.00", invoice[0]);
    assertAmount("157.52", invoice[1]);
    assertAmount(invoice[2].toPlainString(), invoice[1]);
    // the credit note, at the invoice's rate, positive like its own amounts
    BigDecimal[] credit = baseAmounts(usCredit);
    assertAmount("54.80", credit[0]);
    assertAmount(credit[2].toPlainString(), credit[1]);
  }

  @Test
  void documentsPostedBeforeV26GetTheirBaseAmountsFromTheirEntries() throws Exception {
    List<BigDecimal[]> before = new ArrayList<>();
    for (long id : List.of(usInvoice, usCredit, cadInvoice, usLastYear)) {
      before.add(baseAmounts(id));
    }
    String migration;
    try (InputStream in = getClass().getClassLoader()
        .getResourceAsStream("db/migration/V26__sales_invoice_base_amounts.sql")) {
      migration = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    String backfill = migration.substring(migration.indexOf("UPDATE `sales_invoices`"));
    try (Connection c = stack.dataSource().getConnection(); Statement st = c.createStatement()) {
      st.execute("UPDATE sales_invoices SET base_subtotal = NULL, base_total = NULL");
      st.execute(backfill.substring(0, backfill.lastIndexOf(';')));
    }

    List<Long> ids = List.of(usInvoice, usCredit, cadInvoice, usLastYear);
    for (int i = 0; i < ids.size(); i++) {
      BigDecimal[] after = baseAmounts(ids.get(i));
      assertAmount(before.get(i)[0].toPlainString(), after[0]);
      assertAmount(before.get(i)[1].toPlainString(), after[1]);
    }
  }

  @Test
  void aCustomersStatisticsAddUpTheirSalesInTheBaseCurrency() throws Exception {
    JsonNode s = ok(200, send("GET", "/sales/reports/customer-statistics?customerId=" + american, null, admin));

    assertEquals("CAD", s.get("currency").asText());
    assertEquals(today.getYear(), s.get("year").asInt());
    assertAmount("82.20", s.get("salesThisYear")); // 137.00 less the 54.80 credited
    assertAmount("68.50", s.get("salesLastYear")); // 50 USD at 1.37
    assertEquals(2, s.get("postedInvoices").asLong());
    assertEquals(1, s.get("openDrafts").asLong());
    assertEquals(today.toString(), s.get("lastInvoiceDate").asText());

    JsonNode none = ok(200, send("GET", "/sales/reports/customer-statistics?customerId=999", null, admin));
    assertAmount("0", none.get("salesThisYear"));
    assertTrue(none.get("lastInvoiceDate").isNull());
  }

  @Test
  void aPeriodsStatisticsCountEveryCustomerAndTheKpiIsThisMonths() throws Exception {
    int year = today.getYear();
    JsonNode s = ok(200, send("GET", "/sales/reports/statistics?from=" + year + "-01-01&to=" + year + "-12-31",
        null, admin));
    assertAmount("282.20", s.get("netSales")); // 82.20 + 200.00
    assertEquals(2, s.get("invoices").asLong());
    assertEquals(1, s.get("creditNotes").asLong());
    assertEquals(422, send("GET", "/sales/reports/statistics?from=" + year + "-12-31&to=" + year + "-01-01",
        null, admin).statusCode());

    // the KPI: the same figure for this month, its link opening the report with those dates
    JsonNode kpi = null;
    for (JsonNode g : ok(200, send("GET", "/home", null, admin)).get("groups")) {
      for (JsonNode k : g.get("kpis")) {
        if (k.get("key").asText().equals("salesThisMonth")) {
          kpi = k;
        }
      }
    }
    assertTrue(kpi != null, "no salesThisMonth KPI");
    assertEquals("Ventes du mois", kpi.get("label").asText());
    assertEquals("CAD", kpi.get("currency").asText());
    assertEquals(today.withDayOfMonth(1).toString(), kpi.get("link").get("params").get("from").get("value").asText());
    JsonNode month = runReport(kpi.get("link"), Map.of());
    assertAmount(month.get("netSales").asText(), kpi.get("value"));
    assertAmount("282.20", kpi.get("value"));
  }

  @Test
  void theFactBoxesMetaDescribesOpenTheCustomersFiguresAndInvoices() throws Exception {
    JsonNode boxes = resourceMeta("customer").get("layout").get("factboxes");
    assertEquals(2, boxes.size());
    assertEquals("Ventes", boxes.get(0).get("label").asText());
    Map<String, Object> customer = Map.of("id", american);

    JsonNode figures = runReport(boxes.get(0).get("link"), customer);
    assertAmount("82.20", figures.get("salesThisYear"));

    // the list: its filter filled in, its rows the limit, newest first
    JsonNode list = boxes.get(1);
    assertEquals("[\"invoiceNo\",\"kind\",\"invoiceDate\",\"status\",\"total\"]", list.get("columns").toString());
    List<Map<String, Object>> conditions = new ArrayList<>();
    for (JsonNode c : list.get("link").get("where").get("and")) {
      conditions.add(Map.of("field", c.get("field").asText(), "op", c.get("op").asText(),
          "value", filled(c.get("value"), customer)));
    }
    Map<String, Object> body = new LinkedHashMap<>();
    body.put("where", Map.of("and", conditions));
    body.put("page", Map.of("limit", list.get("limit").asInt()));
    JsonNode rows = ok(200, send("QUERY", INVOICES, JSON.writeValueAsString(body), admin)).get("data");
    assertEquals(4, rows.size()); // the invoice, its credit note, the draft, last year's
    assertEquals(usLastYear, rows.get(3).get("id").asLong());

    // on an invoice: its customer's figures
    JsonNode onInvoice = resourceMeta("salesInvoice").get("layout").get("factboxes");
    assertEquals(1, onInvoice.size());
    assertAmount("200.00", runReport(onInvoice.get(0).get("link"), Map.of("customerId", quebec))
        .get("salesThisYear"));

    // a figure opens the rows it counts
    JsonNode drafts = report("salesCustomerStatistics").get("figures").get(3);
    assertEquals("openDrafts", drafts.get("path").asText());
    assertEquals("list", drafts.get("drillDown").fieldNames().next());
    assertTrue(report("salesCustomerStatistics").get("hidden").asBoolean());
  }

  @Test
  void whoeverCantReadInvoicesSeesNoSalesFactBox() throws Exception {
    assertEquals("[]", resourceMeta("customer", viewer).get("layout").get("factboxes").toString());
    assertEquals(403, send("GET", "/sales/reports/customer-statistics?customerId=" + american, null, viewer)
        .statusCode());
  }
}
