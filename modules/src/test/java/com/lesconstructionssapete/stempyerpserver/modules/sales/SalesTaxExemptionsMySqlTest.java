package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;

/**
 * Tax exemptions in the back office (docs/ARCHITECTURE.md §19.7, §33.15 step
 * 8a) against the real schema and the ca-tax profile's types (FIRST_NATIONS,
 * its number required; EXPORT): a customer's exemption on file taken by their
 * drafts while it holds, the taxes it takes off, what posting refuses, a
 * credit note taxed with its invoice's exemption, and the exempt sales report.
 *
 * Customers, all in Quebec: one with a status card on file, one whose card
 * expired yesterday, one with none.
 */
class SalesTaxExemptionsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final String POSTED = SalesModule.POSTED_INVOICES_PATH;
  private static final String CARD = "1234567890";

  private static MySqlTestStack stack;
  private static String admin;
  private static LocalDate today;
  private static long status, expired, plain;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SalesTaxExemptionsMySqlTest.class, AuthSettings.defaults(),
        SalesTaxExemptionsMySqlTest::seed);
    stack.users().setPassword("U1", PASSWORD.toCharArray());
    admin = stack.login("U1", PASSWORD);
    today = LocalDate.now(ZoneId.of("America/Toronto"));
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\":\"" + LocalDate.of(today.getYear(), 1, 1) + "\"}"));
    status = customer("Status card", ", \"taxExemptionCode\": \"FIRST_NATIONS\", \"taxExemptionNumber\": \""
        + CARD + "\", \"taxExemptionExpires\": \"" + today.plusYears(2) + "\"");
    expired = customer("Expired card", ", \"taxExemptionCode\": \"FIRST_NATIONS\", \"taxExemptionNumber\": \"999\","
        + " \"taxExemptionExpires\": \"" + today.minusDays(1) + "\"");
    plain = customer("No card", "");
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  private static final long U1 = 2;

  private static void seed(TestSeed seed) throws SQLException {
    seed.companyWith(ACME, "ACME", TestSeed.WITH_ACCOUNTS);
    seed.user(U1, "U1", "Admin", ACME).member(U1, ACME).administrator(U1, ACME);
    seed.employee(ACME, "S1", "Staff 1", U1);
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body) throws Exception {
    return stack.send(method, path, body, admin);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static long customer(String name, String more) throws Exception {
    long cad = stack.idOf("currencies", ACME, "CAD");
    return ok(201, send("POST", "/masterdata/customers", """
        {"name": "%s", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"%s}"""
        .formatted(name, cad, more))).get("id").asLong();
  }

  /** A one-line draft of 100.00 dated today; {@code more} adds header fields. */
  private static JsonNode draft(long customer, String more) throws Exception {
    return ok(201, send("POST", INVOICES, """
        {"customerId": %d, "invoiceDate": "%s"%s,
         "lines": [{"description": "Lumber", "quantity": "1", "unitPrice": "100"}]}"""
        .formatted(customer, today, more)));
  }

  private static long post(JsonNode draft) throws Exception {
    long id = draft.get("id").asLong();
    ok(200, send("POST", INVOICES + "/" + id + "/post", null));
    return id;
  }

  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out.stream().sorted().toList();
  }

  private static void assertAmount(String expected, JsonNode value) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(value.asText())),
        "expected " + expected + ", was " + value);
  }

  // ---- the customer ----

  @Test
  void aCustomersExemptionNamesAKnownTypeAndItsNumber() throws Exception {
    long cad = stack.idOf("currencies", ACME, "CAD");
    String base = "{\"name\": \"x\", \"currencyId\": " + cad + ", \"countryCode\": \"US\", ";
    assertEquals(List.of("taxExemptionNumber:REQUIRED"), errors(send("POST", "/masterdata/customers",
        base + "\"taxExemptionCode\": \"FIRST_NATIONS\"}")));
    assertEquals(List.of("taxExemptionCode:UNKNOWN_TAX_EXEMPTION"), errors(send("POST", "/masterdata/customers",
        base + "\"taxExemptionCode\": \"NOPE\"}")));
    assertEquals(List.of("taxExemptionCode:REQUIRED"), errors(send("POST", "/masterdata/customers",
        base + "\"taxExemptionNumber\": \"1\"}")));
    // an export needs no number
    customer("Abroad", ", \"taxExemptionCode\": \"EXPORT\"");
  }

  // ---- drafts and posting ----

  @Test
  void aDraftTakesTheCustomersExemptionAndChargesNoTax() throws Exception {
    JsonNode d = draft(status, "");
    assertEquals("FIRST_NATIONS", d.get("taxExemptionCode").asText());
    assertEquals(CARD, d.get("taxExemptionNumber").asText());
    assertAmount("0", d.get("gstAmount"));
    assertAmount("0", d.get("qstAmount"));
    assertAmount("100.00", d.get("total"));

    JsonNode posted = ok(200, send("GET", POSTED + "/" + post(d), null));
    assertEquals("FIRST_NATIONS", posted.get("taxExemptionCode").asText());
    assertEquals(CARD, posted.get("taxExemptionNumber").asText());
    assertAmount("0", posted.get("taxTotal"));
    assertAmount("100.00", posted.get("total"));
  }

  @Test
  void anExpiredExemptionIsNotTaken() throws Exception {
    JsonNode d = draft(expired, "");
    assertTrue(d.get("taxExemptionCode").isNull(), d.toString());
    assertAmount("14.98", d.get("taxTotal"));
  }

  @Test
  void anExemptionMayBeGivenOnTheDraftAndPostsWithTheNumberItsTypeRequires() throws Exception {
    JsonNode d = draft(plain, ", \"taxExemptionCode\": \"FIRST_NATIONS\", \"taxExemptionHolder\": \"J. Tremblay\"");
    assertAmount("0", d.get("taxTotal")); // a draft may wait for its number
    long id = d.get("id").asLong();
    assertEquals(List.of("taxExemptionNumber:REQUIRED"), errors(send("POST", INVOICES + "/" + id + "/post", null)));

    ok(200, send("PATCH", INVOICES + "/" + id, "{\"version\": 0, \"taxExemptionNumber\": \"42\"}"));
    ok(200, send("POST", INVOICES + "/" + id + "/post", null));
    assertEquals("J. Tremblay", ok(200, send("GET", POSTED + "/" + id, null)).get("taxExemptionHolder").asText());

    // an export: no number
    JsonNode export = draft(plain, ", \"taxExemptionCode\": \"EXPORT\"");
    assertAmount("100.00", export.get("total"));
    post(export);
    // a holder or a number needs a type
    assertEquals(List.of("lines:NO_LINES", "taxExemptionCode:REQUIRED"), errors(send("POST", INVOICES, """
        {"customerId": %d, "invoiceDate": "%s", "taxExemptionHolder": "x"}""".formatted(plain, today))));
  }

  @Test
  void changingCustomerTakesTheNewCustomersExemption() throws Exception {
    JsonNode d = draft(plain, "");
    long id = d.get("id").asLong();
    assertAmount("14.98", d.get("taxTotal"));

    JsonNode toStatus = ok(200, send("PATCH", INVOICES + "/" + id, "{\"version\": 0, \"customerId\": " + status + "}"));
    assertEquals("FIRST_NATIONS", toStatus.get("taxExemptionCode").asText());
    assertAmount("0", toStatus.get("taxTotal"));

    JsonNode back = ok(200, send("PATCH", INVOICES + "/" + id, "{\"version\": 1, \"customerId\": " + plain + "}"));
    assertTrue(back.get("taxExemptionCode").isNull(), back.toString());
    assertAmount("14.98", back.get("taxTotal"));
  }

  @Test
  void aCreditNoteIsTaxedWithItsInvoicesExemption() throws Exception {
    long invoice = post(draft(status, ""));
    // the request leaves the exemption out: the credit note takes the invoice's anyway
    JsonNode credit = ok(201, send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "creditedInvoiceId": %d, "invoiceDate": "%s",
         "lines": [{"description": "Lumber back", "quantity": "1", "unitPrice": "40"}]}"""
        .formatted(invoice, today)));
    assertEquals("FIRST_NATIONS", credit.get("taxExemptionCode").asText());
    assertEquals(CARD, credit.get("taxExemptionNumber").asText());
    assertAmount("0", credit.get("taxTotal"));
    assertAmount("40.00", credit.get("total"));
    post(credit);
  }

  // ---- the report ----

  @Test
  void theReportListsThePeriodsExemptDocuments() throws Exception {
    long invoice = post(draft(status, ""));
    long credit = post(ok(201, send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "creditedInvoiceId": %d, "invoiceDate": "%s",
         "lines": [{"description": "Lumber back", "quantity": "1", "unitPrice": "25"}]}"""
        .formatted(invoice, today))));
    post(draft(plain, "")); // taxed: not in the report

    JsonNode r = ok(200, send("GET", "/sales/reports/tax-exemptions?from=" + today + "&to=" + today
        + "&code=FIRST_NATIONS", null));
    assertEquals("CAD", r.get("currency").asText());
    JsonNode invoiceRow = null, creditRow = null;
    BigDecimal sum = BigDecimal.ZERO;
    for (JsonNode row : r.get("rows")) {
      assertEquals("FIRST_NATIONS", row.get("exemptionCode").asText());
      sum = sum.add(new BigDecimal(row.get("baseSubtotal").asText()));
      if (row.get("id").asLong() == invoice) {
        invoiceRow = row;
      } else if (row.get("id").asLong() == credit) {
        creditRow = row;
      }
    }
    assertTrue(invoiceRow != null && creditRow != null, r.toString());
    assertEquals(CARD, invoiceRow.get("exemptionNumber").asText());
    assertEquals("Status card", invoiceRow.get("customerName").asText());
    assertAmount("100.00", invoiceRow.get("baseSubtotal"));
    assertAmount("-25.00", creditRow.get("baseSubtotal"));
    assertAmount(sum.toPlainString(), r.get("totals").get("baseSubtotal"));

    JsonNode exports = ok(200, send("GET", "/sales/reports/tax-exemptions?from=" + today + "&to=" + today
        + "&code=EXPORT", null));
    exports.get("rows").forEach(row -> assertEquals("EXPORT", row.get("exemptionCode").asText()));
  }
}
