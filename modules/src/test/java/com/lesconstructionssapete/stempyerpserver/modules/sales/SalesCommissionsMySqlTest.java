package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;

/**
 * Staff, sales staff and commissions on sales invoices (docs/ARCHITECTURE.md
 * §33.11) against MySQL: who a new invoice goes to, the sales staff posting
 * requires, the entries posting writes (a product's rate, its category's, the
 * plan's default; in the base currency; a credit note's negative), moving a
 * posted invoice's lines to someone else, and the two reports.
 */
class SalesCommissionsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final String DATE = "2026-11-15"; // within the seeded tax rates
  private static final long CAD = 1;
  private static final long USD = 2;

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin; // U1: ADMINISTRATOR, sales staff ALICE
  private static String clerk; // U2: drafts, not sales staff, may not reassign

  private static long quebec, american;
  private static long bolts, drill, labour;
  private static long alice, bob, carol, retired;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SalesCommissionsMySqlTest.class, AuthSettings.defaults(),
        SalesCommissionsMySqlTest::seed);
    for (String u : List.of("U1", "U2")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    clerk = stack.login("U2", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());

    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\":\"2026-01-01\"}", admin));
    long receivables = account("1200", "ASSET", ",\"manualPosting\":false");
    long sales = account("4000", "REVENUE", "");
    long gst = account("2310", "LIABILITY", ",\"manualPosting\":false");
    long qst = account("2320", "LIABILITY", ",\"manualPosting\":false");
    ok(201, send("POST", SalesModule.SETUP_PATH, """
        {"receivablesAccountId": %d, "revenueAccountId": %d, "gstAccountId": %d, "qstAccountId": %d}"""
        .formatted(receivables, sales, gst, qst), admin));
    ok(201, send("POST", "/company/exchange-rates",
        "{\"currencyId\": %d, \"startingDate\": \"2026-01-01\", \"rate\": \"1.37\"}".formatted(USD), admin));

    quebec = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Quebec client", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC",
         "postalCode": "H2X 1Y4"}""".formatted(CAD), admin)));
    american = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "US client", "currencyId": %d, "countryCode": "US"}""".formatted(USD), admin)));
    long hardware = category("HW", "Hardware");
    long services = category("LAB", "Labour");
    bolts = product("BOLT", "Bolts", "100.0000", hardware);
    drill = product("DRILL", "Drill", "200.0000", hardware);
    labour = product("LAB-H", "Labour hour", "50.0000", services);

    // the standard plan: 2% by default, 5% on hardware, 8% on the drill
    long standard = id(ok(201, send("POST", "/sales/commission-plans", """
        {"code": "STD", "name": "Standard", "defaultRatePercent": "2",
         "rates": [{"productCategoryId": %d, "ratePercent": "5"}, {"productId": %d, "ratePercent": "8"}]}"""
        .formatted(hardware, drill), admin)));
    alice = staff("ALICE", "Alice", ",\"userId\": 1, \"commissionPlanId\": " + standard);
    bob = staff("BOB", "Bob (outside rep)", ",\"commissionPlanId\": " + standard);
    carol = staff("CAROL", "Carol (no plan)", "");
    retired = staff("OLD", "Retired", ",\"isEnabled\": false");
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
        + "(2, 'USD', 'US dollar', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("INSERT INTO units_of_measure (id, code, description, version, created_at, updated_at, is_enabled) VALUES (1, 'UN', 'Unit', 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE)");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'U1', 'Admin', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 1, 'U2', 'Clerk', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES (1, 1, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP())");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (11, 'SALES_CLERK', 'Clerk', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("""
        INSERT INTO role_permissions (role_id, permission) VALUES
          (11, 'sales.invoice.read'), (11, 'sales.invoice.create'), (11, 'sales.invoice.update')""");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at)
        SELECT 1, 1, id, UTC_TIMESTAMP() FROM roles WHERE code = 'ADMINISTRATOR'""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES (2, 1, 11, UTC_TIMESTAMP())");
  }

  // ---- tests ----

  @Test
  void aNewInvoiceGoesToWhoeverCreatesItWhenTheyAreSalesStaff() throws Exception {
    assertEquals(alice, ok(200, send("GET", INVOICES + "/new", null, admin)).get("salesStaffId").asLong());
    assertTrue(ok(200, send("GET", INVOICES + "/new", null, clerk)).get("salesStaffId").isNull());

    JsonNode mine = ok(201, send("POST", INVOICES, invoice(DATE, "", line(bolts, "1", "")), admin));
    assertEquals(alice, mine.get("salesStaffId").asLong());
    assertTrue(mine.get("lines").get(0).get("salesStaffId").isNull()); // the invoice's, until posted
    JsonNode theirs = ok(201, send("POST", INVOICES, invoice(DATE, "", line(bolts, "1", "")), clerk));
    assertTrue(theirs.get("salesStaffId").isNull());
    // named on purpose: kept
    JsonNode bobs = ok(201, send("POST", INVOICES, invoice(DATE, ",\"salesStaffId\": " + bob,
        line(bolts, "1", "")), admin));
    assertEquals(bob, bobs.get("salesStaffId").asLong());
  }

  @Test
  void postingNeedsAnEnabledSalesStaffMemberOnEveryLine() throws Exception {
    // the clerk is no sales staff: nobody on the invoice
    long nobody = id(ok(201, send("POST", INVOICES, invoice(DATE, "", line(bolts, "1", "") + ", "
        + line(labour, "1", ",\"salesStaffId\": " + bob)), clerk)));
    assertEquals(List.of("lines[0].salesStaffId:SALES_STAFF_REQUIRED"), errors(post(nobody, admin)));

    // a disabled member is refused where newly named, header or line
    assertEquals(List.of("salesStaffId:SALES_STAFF_DISABLED"), errors(send("POST", INVOICES,
        invoice(DATE, ",\"salesStaffId\": " + retired, line(bolts, "1", "")), admin)));
    assertEquals(List.of("lines[0].salesStaffId:SALES_STAFF_DISABLED"), errors(send("POST", INVOICES,
        invoice(DATE, "", line(bolts, "1", ",\"salesStaffId\": " + retired)), admin)));
    assertEquals(List.of("salesStaffId:INVALID_REFERENCE"), errors(send("POST", INVOICES,
        invoice(DATE, ",\"salesStaffId\": 999999", line(bolts, "1", "")), admin)));

    // one disabled after it was saved stays on the draft, but the draft no longer posts
    long dave = staff("DAVE", "Dave", "");
    JsonNode draft = ok(201, send("POST", INVOICES, invoice(DATE, ",\"salesStaffId\": " + dave,
        line(bolts, "1", "")), admin));
    ok(200, send("PATCH", "/sales/sales-staff/" + dave, "{\"version\": 0, \"isEnabled\": false}", admin));
    ok(200, send("PATCH", INVOICES + "/" + id(draft), "{\"version\": %d, \"notes\": \"kept\"}"
        .formatted(draft.get("version").asLong()), admin));
    assertEquals(List.of("lines[0].salesStaffId:SALES_STAFF_DISABLED"), errors(post(id(draft), admin)));
    assertEquals(0, count("SELECT COUNT(*) FROM commission_entries WHERE invoice_id = " + id(draft)));
  }

  @Test
  void eachLineEarnsItsProductsRateElseItsCategorysElseThePlans() throws Exception {
    long inv = id(ok(201, send("POST", INVOICES, invoice(DATE, "", String.join(", ",
        line(bolts, "2", ""), line(drill, "1", ""), line(labour, "3", ",\"salesStaffId\": " + bob),
        "{\"description\": \"Delivery\", \"quantity\": \"1\", \"unitPrice\": \"25\"}",
        line(bolts, "1", ",\"salesStaffId\": " + carol))), admin)));
    JsonNode posted = ok(200, post(inv, admin));

    assertEquals(List.of(
        "ALICE 1 POSTING 200 5 10", // hardware
        "ALICE 2 POSTING 200 8 16", // the drill's own rate
        "BOB 3 POSTING 150 2 3", // labour: the plan's default, the line's own member
        "ALICE 4 POSTING 25 2 0.5", // free text: the default
        "CAROL 5 POSTING 100 0 0"), // no plan: the sale counts, nothing earned
        entries(inv));
    // posting wrote on each line who it went to, and who made the sale
    List<Long> lineStaff = new ArrayList<>();
    posted.get("lines").forEach(l -> lineStaff.add(l.get("salesStaffId").asLong()));
    assertEquals(List.of(alice, alice, bob, alice, carol), lineStaff);
    assertEquals(1, posted.get("staffId").asLong());
  }

  @Test
  void commissionsAreInTheBaseCurrencyAndACreditNoteClawsThemBack() throws Exception {
    // a USD invoice: 100 USD at 1.37 is 137.00 CAD of sales
    long usd = id(ok(201, send("POST", INVOICES, """
        {"customerId": %d, "invoiceDate": "%s", "placeOfSupply": "CA-QC",
         "lines": [{"description": "Consulting", "quantity": "1", "unitPrice": "100"}]}"""
        .formatted(american, DATE), admin)));
    ok(200, post(usd, admin));
    assertEquals(List.of("ALICE 1 POSTING 137 2 2.74"), entries(usd));

    long inv = id(ok(201, send("POST", INVOICES, invoice(DATE, "", line(bolts, "2", "")), admin)));
    ok(200, post(inv, admin));
    long note = id(ok(201, send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "creditedInvoiceId": %d, "invoiceDate": "%s", "lines": [%s]}"""
        .formatted(inv, DATE, line(bolts, "1", "")), admin)));
    ok(200, post(note, admin));
    assertEquals(List.of("ALICE 1 POSTING -100 5 -5"), entries(note));
  }

  @Test
  void aPostedInvoicesLinesMoveToAnotherMemberWithTheirCommissions() throws Exception {
    long inv = id(ok(201, send("POST", INVOICES, invoice(DATE, "", line(bolts, "2", "") + ", "
        + line(labour, "2", "")), admin)));
    JsonNode posted = ok(200, post(inv, admin));
    assertEquals(List.of("ALICE 1 POSTING 200 5 10", "ALICE 2 POSTING 100 2 2"), entries(inv));

    // the labour line was Bob's: Alice's 2.00 goes, Bob earns his own rate on the same 100.00
    JsonNode moved = ok(200, reassign(inv, "{\"salesStaffId\": %d, \"lineNo\": 2, \"version\": %d}"
        .formatted(bob, posted.get("version").asLong()), admin));
    assertEquals(List.of("ALICE 1 POSTING 200 5 10", "ALICE 2 POSTING 100 2 2",
        "ALICE 2 REASSIGNMENT -100 2 -2", "BOB 2 REASSIGNMENT 100 2 2"), entries(inv));
    assertEquals(bob, moved.get("lines").get(1).get("salesStaffId").asLong());
    assertEquals(alice, moved.get("salesStaffId").asLong()); // one line moved: the header stays
    assertEquals(posted.get("version").asLong() + 1, moved.get("version").asLong());
    assertAmount(posted.get("total").asText(), moved.get("total")); // the amounts never change

    // the whole invoice to Carol, who has no plan: what each earned goes, she earns nothing
    JsonNode all = ok(200, reassign(inv, "{\"salesStaffId\": %d}".formatted(carol), admin));
    assertEquals(List.of("ALICE 1 POSTING 200 5 10", "ALICE 2 POSTING 100 2 2",
        "ALICE 2 REASSIGNMENT -100 2 -2", "BOB 2 REASSIGNMENT 100 2 2",
        "ALICE 1 REASSIGNMENT -200 5 -10", "CAROL 1 REASSIGNMENT 200 0 0",
        "BOB 2 REASSIGNMENT -100 2 -2", "CAROL 2 REASSIGNMENT 100 0 0"), entries(inv));
    assertEquals(carol, all.get("salesStaffId").asLong());
    assertEquals(0, count("SELECT COALESCE(SUM(commission_amount), 0) FROM commission_entries WHERE invoice_id = "
        + inv));
    // again to the same member: nothing moves
    ok(200, reassign(inv, "{\"salesStaffId\": %d}".formatted(carol), admin));
    assertEquals(8, entries(inv).size());
    assertEquals(2, count("SELECT COUNT(*) FROM audit_log WHERE entity = 'salesInvoice' AND entity_id = " + inv
        + " AND action = 'SALES_STAFF_REASSIGNED'"));
  }

  @Test
  void aReassignmentIsForPostedInvoicesEnabledMembersAndItsPermission() throws Exception {
    long draft = id(ok(201, send("POST", INVOICES, invoice(DATE, "", line(bolts, "1", "")), admin)));
    refused(409, "NOT_POSTED", reassign(draft, "{\"salesStaffId\": %d}".formatted(bob), admin));

    long inv = id(ok(201, send("POST", INVOICES, invoice(DATE, "", line(bolts, "1", "")), admin)));
    JsonNode posted = ok(200, post(inv, admin));
    refused(403, "PERMISSION_DENIED", reassign(inv, "{\"salesStaffId\": %d}".formatted(bob), clerk));
    assertEquals(List.of("salesStaffId:SALES_STAFF_DISABLED"),
        errors(reassign(inv, "{\"salesStaffId\": %d}".formatted(retired), admin)));
    assertEquals(List.of("salesStaffId:REQUIRED"), errors(reassign(inv, "{}", admin)));
    assertEquals(List.of("lineNo:UNKNOWN_LINE"),
        errors(reassign(inv, "{\"salesStaffId\": %d, \"lineNo\": 7}".formatted(bob), admin)));
    HttpResponse<String> stale = reassign(inv, "{\"salesStaffId\": %d, \"version\": %d}"
        .formatted(bob, posted.get("version").asLong() - 1), admin);
    refused(409, "VERSION_CONFLICT", stale);
    assertEquals(id(posted), MySqlTestStack.json(stale).get("current").get("id").asLong());
    assertEquals(List.of("ALICE 1 POSTING 100 5 5"), entries(inv));

    // offered on posted documents only, to those who may
    assertEquals("[{\"name\":\"reassignSalesStaff\",\"confirm\":null}]",
        posted.get("_meta").get("actions").toString());
    assertEquals("[]", ok(200, send("GET", INVOICES + "/" + inv, null, clerk)).get("_meta").get("actions")
        .toString());
  }

  @Test
  void theReportsAddUpCommissionsPerSalesStaffAndSalesPerStaff() throws Exception {
    String day = "2026-11-20";
    long inv = id(ok(201, send("POST", INVOICES, invoice(day, "", line(bolts, "2", "") + ", "
        + line(labour, "3", ",\"salesStaffId\": " + bob)), admin)));
    ok(200, post(inv, admin));
    long note = id(ok(201, send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "creditedInvoiceId": %d, "invoiceDate": "%s", "lines": [%s]}"""
        .formatted(inv, day, line(bolts, "1", "")), admin)));
    ok(200, post(note, admin));

    JsonNode report = ok(200, send("GET", "/sales/reports/commissions?from=%s&to=%s".formatted(day, day), null,
        admin));
    assertEquals("CAD", report.get("currency").asText());
    assertEquals(2, report.get("rows").size());
    JsonNode a = report.get("rows").get(0);
    assertEquals("ALICE", a.get("code").asText());
    assertAmount("100", a.get("netSales")); // 200 sold, 100 credited
    assertAmount("5", a.get("commission"));
    JsonNode b = report.get("rows").get(1);
    assertEquals("BOB", b.get("code").asText());
    assertAmount("150", b.get("netSales"));
    assertAmount("3", b.get("commission"));
    assertAmount("250", report.get("totals").get("netSales"));
    assertAmount("8", report.get("totals").get("commission"));
    // one member's
    assertEquals(1, ok(200, send("GET", "/sales/reports/commissions?from=%s&to=%s&salesStaffId=%d"
        .formatted(day, day, bob), null, admin)).get("rows").size());
    refused(403, "PERMISSION_DENIED", send("GET", "/sales/reports/commissions?from=%s&to=%s".formatted(day, day), null,
        clerk));

    JsonNode byStaff = ok(200, send("GET", "/sales/reports/sales-by-staff?from=%s&to=%s".formatted(day, day), null,
        clerk));
    assertEquals(1, byStaff.get("rows").size());
    JsonNode row = byStaff.get("rows").get(0);
    assertEquals("U1", row.get("userNo").asText());
    assertEquals(1, row.get("invoices").asLong());
    assertEquals(1, row.get("creditNotes").asLong());
    assertAmount("250", row.get("netSales"));
  }

  @Test
  void plansNameEachTargetOnceAndAUserIsSalesStaffOnce() throws Exception {
    assertEquals(List.of("rates[0].productCategoryId:RATE_TARGET_REQUIRED",
        "rates[1].productCategoryId:RATE_TARGET_REQUIRED"), errors(send("POST", "/sales/commission-plans", """
            {"code": "BAD", "name": "Bad", "rates": [{"ratePercent": "1"},
             {"productId": %d, "productCategoryId": 1, "ratePercent": "1"}]}""".formatted(bolts), admin)));
    assertEquals(List.of("rates[1].productId:DUPLICATE_RATE"), errors(send("POST", "/sales/commission-plans", """
        {"code": "DUP", "name": "Dup", "rates": [{"productId": %d, "ratePercent": "1"},
         {"productId": %d, "ratePercent": "2"}]}""".formatted(bolts, bolts), admin)));
    assertEquals(List.of("defaultRatePercent:TOO_LARGE"), errors(send("POST", "/sales/commission-plans",
        "{\"code\": \"BIG\", \"name\": \"Big\", \"defaultRatePercent\": \"101\"}", admin)));
    assertEquals(List.of("userId:ALREADY_EXISTS"), errors(send("POST", "/sales/sales-staff",
        "{\"code\": \"ALICE2\", \"name\": \"Alice again\", \"userId\": 1}", admin)));
    // the entries are read-only: no route writes them
    assertEquals(404, send("POST", "/sales/commission-entries", "{}", admin).statusCode());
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

  /** A 422's errors as "field:CODE". */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out;
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static long account(String no, String type, String more) throws Exception {
    return id(ok(201, send("POST", "/gl/accounts", "{\"accountNo\":\"%s\",\"name\":\"Account %s\",\"accountType\":\"%s\"%s}"
        .formatted(no, no, type, more), admin)));
  }

  private static long category(String code, String description) throws Exception {
    return id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"%s\",\"description\":\"%s\"}".formatted(code, description), admin)));
  }

  private static long product(String no, String name, String price, long category) throws Exception {
    return id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "%s", "name": "%s", "unitAmount": "%s", "currencyId": 1, "unitOfMeasureId": 1,
         "productCategoryId": %d}""".formatted(no, name, price, category), admin)));
  }

  private static long staff(String code, String name, String more) throws Exception {
    return id(ok(201, send("POST", "/sales/sales-staff", "{\"code\": \"%s\", \"name\": \"%s\"%s}"
        .formatted(code, name, more), admin)));
  }

  /** A Quebec invoice; {@code header} adds fields (with a leading comma). */
  private static String invoice(String date, String header, String lines) {
    return "{\"customerId\": %d, \"invoiceDate\": \"%s\"%s, \"lines\": [%s]}".formatted(quebec, date, header,
        lines);
  }

  private static String line(long product, String quantity, String more) {
    return "{\"productId\": %d, \"quantity\": \"%s\"%s}".formatted(product, quantity, more);
  }

  private static HttpResponse<String> post(long invoice, String token) throws Exception {
    return send("POST", INVOICES + "/" + invoice + "/post", null, token);
  }

  private static HttpResponse<String> reassign(long invoice, String body, String token) throws Exception {
    return send("POST", INVOICES + "/" + invoice + "/reassign-sales-staff", body, token);
  }

  /** The document's commission entries in order, as "CODE lineNo KIND basis rate commission". */
  private static List<String> entries(long invoice) {
    return uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT s.code, l.line_no, e.kind, e.basis_amount, e.rate_percent, e.commission_amount
        FROM commission_entries e
        JOIN sales_staff s ON s.id = e.sales_staff_id
        JOIN sales_invoice_lines l ON l.id = e.line_id
        WHERE e.invoice_id = ? ORDER BY e.id""",
        rs -> String.join(" ", rs.getString(1), String.valueOf(rs.getLong(2)), rs.getString(3),
            plain(rs.getBigDecimal(4)), plain(rs.getBigDecimal(5)), plain(rs.getBigDecimal(6))),
        invoice));
  }

  private static String plain(BigDecimal d) {
    return d.signum() == 0 ? "0" : d.stripTrailingZeros().toPlainString();
  }

  private static long count(String sql) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, sql, rs -> rs.getLong(1)).orElseThrow());
  }

  private static void assertAmount(String expected, JsonNode value) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(value.asText())),
        "expected " + expected + ", was " + value);
  }
}
