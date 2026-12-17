package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * Sales invoices and credit notes move stock (docs/ARCHITECTURE.md §30.8,
 * §30.9, §30.11 step 6) against MySQL: a sale out of the invoice's location
 * at the average cost, its cost of goods sold in the invoice's own entry; a
 * credit note bringing it back at the cost it left at, or crediting money
 * only; what remains to bring back per line; the setup's default location;
 * what a draft and a posting refuse, with nothing written.
 *
 * Books of ACME (2026, the ca-accounts profile): 1300 Inventory, 5000 Cost of
 * goods sold, 3900 Opening balance equity. Locations of ACME's warehouse (site 10, the
 * employee's store is 1): 1
 * WH-STOCK (sellable, the company's WARN), 2 WH-DEF (defective: not
 * sellable), 3 WH-BLOCK (sellable, blocks stock below zero), 4 WH-OFF
 * (disabled).
 */
class SalesStockMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final String DATE = "2026-11-15";
  private static final long STOCK = 1, DEFECTIVE = 2, BLOCKING = 3, DISABLED = 4;

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin;
  private static long cad, unit, category, quebec;
  private static int products;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SalesStockMySqlTest.class, AuthSettings.defaults(), SalesStockMySqlTest::seed);
    stack.users().setPassword("U1", PASSWORD.toCharArray());
    admin = stack.login("U1", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());

    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\":\"2026-01-01\"}"));
    cad = stack.idOf("currencies", ACME, "CAD");
    unit = stack.idOf("units_of_measure", ACME, "UN");
    category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"LUMBER\",\"description\":\"Lumber\"}")));
    quebec = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Quebec client", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC",
         "postalCode": "H2X 1Y4"}""".formatted(cad))));
    // new invoices leave from WH-STOCK
    JsonNode setup = ok(200, send("QUERY", SalesModule.SETUP_PATH, "{}")).get("data").get(0);
    ok(200, send("PATCH", SalesModule.SETUP_PATH + "/" + id(setup), "{\"version\": %d, \"defaultLocationId\": %d}"
        .formatted(setup.get("version").asLong(), STOCK)));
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
    seed.user(U1, "U1", "Admin", ACME);
    seed.member(U1, ACME);
    seed.administrator(U1, ACME);
    seed.employee(ACME, "S1", "Staff 1", U1);
    seed.st().execute("""
        INSERT INTO sites (id, company_id, code, name, kind, created_by, updated_by, version, country_code,
                           is_enabled, created_at, updated_at) VALUES
          (10, 2, 'WH', 'Warehouse', 'WAREHOUSE', 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'WH-STOCK', 'Stock', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (2, 2, 10, 'WH-DEF', 'Defective', 'DEFECTIVE', FALSE, 'BLOCK', 2, 2, 0, TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP()),
          (3, 2, 10, 'WH-BLOCK', 'Counted', 'STOCK', TRUE, 'BLOCK', 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (4, 2, 10, 'WH-OFF', 'Closed', 'STOCK', TRUE, NULL, 2, 2, 0, FALSE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body) throws Exception {
    return stack.send(method, path, body, admin);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static void refused(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
  }

  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    return problems(MySqlTestStack.json(r).get("errors"));
  }

  private static List<String> problems(JsonNode list) {
    List<String> out = new ArrayList<>();
    list.forEach(p -> out.add(p.get("field").asText() + ":" + p.get("code").asText()));
    return out.stream().sorted().toList();
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  /** A new product priced 100; {@code type} INVENTORY, NON_INVENTORY or SERVICE. */
  private static long product(String type) throws Exception {
    products++;
    return id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-%d", "name": "Product %d", "type": "%s", "unitAmount": "100", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d}""".formatted(products, products, type, cad, unit,
        category))));
  }

  /** Stock brought in by a posted inventory journal (opening balance). */
  private static void opening(long product, long location, String quantity, String unitCost) throws Exception {
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [{"lineType": "OPENING", "productId": %d,
         "locationId": %d, "quantity": "%s", "unitCost": "%s"}]}""".formatted(DATE, product, location, quantity,
        unitCost))));
    ok(200, send("POST", "/inventory/journals/" + journal + "/post", null));
  }

  private static String line(long product, String quantity) {
    return "{\"productId\": %d, \"quantity\": \"%s\"}".formatted(product, quantity);
  }

  /** A new invoice to the Quebec client; {@code more} adds header fields (with a leading comma). */
  private static HttpResponse<String> invoice(String more, String... lines) throws Exception {
    return send("POST", INVOICES, "{\"customerId\": %d, \"invoiceDate\": \"%s\"%s, \"lines\": [%s]}"
        .formatted(quebec, DATE, more, String.join(", ", lines)));
  }

  /** A new credit note of {@code invoiceId}; {@code more} adds header fields (with a leading comma). */
  private static HttpResponse<String> creditNote(long invoiceId, String more, String... lines) throws Exception {
    return send("POST", INVOICES, "{\"kind\": \"CREDIT_NOTE\", \"creditedInvoiceId\": %d, \"invoiceDate\": \"%s\"%s,"
        .formatted(invoiceId, DATE, more) + " \"lines\": [%s]}".formatted(String.join(", ", lines)));
  }

  /**
   * The draft with its location cleared: a new document always takes the
   * setup's default (null sent or left out are the same), a later change may
   * clear it.
   */
  private static JsonNode withoutLocation(JsonNode draft) throws Exception {
    JsonNode cleared = ok(200, send("PATCH", INVOICES + "/" + id(draft), "{\"version\": %d, \"locationId\": null}"
        .formatted(draft.get("version").asLong())));
    assertTrue(cleared.get("locationId").isNull(), cleared.toString());
    return cleared;
  }

  private static HttpResponse<String> post(long id) throws Exception {
    return send("POST", INVOICES + "/" + id + "/post", null);
  }

  private static BigDecimal onHand(long product, long location) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT on_hand FROM inventory_balances WHERE product_id = ? AND location_id = ?",
        rs -> rs.getBigDecimal(1), product, location)).orElse(BigDecimal.ZERO);
  }

  /** The stock lines of a GL entry (1300 and 5000): account number -> debit (above zero) or credit (below). */
  private static Map<String, BigDecimal> stockLines(long entryId) {
    Map<String, BigDecimal> out = new TreeMap<>();
    uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT a.account_no, l.debit - l.credit FROM gl_journal_lines l JOIN gl_accounts a ON a.id = l.account_id
        WHERE l.entry_id = ? AND a.account_no IN ('1300', '5000')""",
        rs -> Map.entry(rs.getString(1), rs.getBigDecimal(2)), entryId))
        .forEach(e -> out.merge(e.getKey(), e.getValue().stripTrailingZeros(), BigDecimal::add));
    return out;
  }

  private static Map<String, BigDecimal> amounts(String... accountsAndAmounts) {
    Map<String, BigDecimal> out = new TreeMap<>();
    for (int i = 0; i < accountsAndAmounts.length; i += 2) {
      out.put(accountsAndAmounts[i], new BigDecimal(accountsAndAmounts[i + 1]).stripTrailingZeros());
    }
    return out;
  }

  /** The source of each ledger entry the document wrote, with the GL entry that carries its value. */
  private static List<String> ledger(long documentId) {
    return uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT e.entry_type, e.quantity, e.location_id, v.journal_entry_id FROM inventory_entries e
        JOIN inventory_value_entries v ON v.entry_id = e.id
        WHERE e.source_type IN ('sales.invoice', 'sales.credit-note') AND e.source_id = ? ORDER BY e.id""",
        rs -> rs.getString(1) + " " + rs.getBigDecimal(2).stripTrailingZeros().toPlainString() + " @"
            + rs.getLong(3) + " je" + rs.getLong(4), documentId));
  }

  private static void assertAmount(String expected, JsonNode value) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(value.asText())),
        "expected " + expected + ", was " + value);
  }

  // ---- invoices ----

  @Test
  void anInvoiceTakesItsStockOutAtTheAverageCostAndPostsItsCostOfGoodsSold() throws Exception {
    long beams = product("INVENTORY");
    opening(beams, STOCK, "10", "4");
    long service = product("SERVICE");

    JsonNode draft = ok(201, invoice("", line(beams, "3"), line(service, "1")));
    assertEquals(STOCK, draft.get("locationId").asLong(), "the setup's default location");
    JsonNode posted = ok(200, post(id(draft)));

    assertEquals(0, new BigDecimal("7").compareTo(onHand(beams, STOCK)));
    long entry = posted.get("journalEntryId").asLong();
    // one entry: the invoice's revenue and taxes, and the cost of what left
    assertEquals(amounts("1300", "-12", "5000", "12"), stockLines(entry));
    assertEquals(List.of("SALE -3 @1 je" + entry), ledger(id(posted)));
    JsonNode beamLine = posted.get("lines").get(0);
    assertAmount("12", beamLine.get("costAmount"));
    assertTrue(beamLine.get("inventoryEntryId").asLong() > 0, beamLine.toString());
    // the service moved nothing
    assertTrue(posted.get("lines").get(1).get("inventoryEntryId").isNull());
  }

  @Test
  void anInvoiceWithoutStockNeedsNoLocation() throws Exception {
    long service = product("SERVICE");
    long bought = product("NON_INVENTORY");
    JsonNode draft = withoutLocation(ok(201, invoice("", line(service, "1"), line(bought, "2"),
        "{\"description\": \"Delivery\", \"quantity\": \"1\", \"unitPrice\": \"25\"}")));
    JsonNode posted = ok(200, post(id(draft)));
    assertEquals("POSTED", posted.get("status").asText());
    assertEquals(Map.of(), stockLines(posted.get("journalEntryId").asLong()));
  }

  @Test
  void anInvoiceWithStockAndNoLocationIsAWarningThenRefusedWithoutANumber() throws Exception {
    long beams = product("INVENTORY");
    opening(beams, STOCK, "5", "4");

    JsonNode draft = withoutLocation(ok(201, invoice("", line(beams, "1"))));
    JsonNode calculated = ok(200, send("POST", INVOICES + "/" + id(draft) + "/calculate", "{}"));
    assertEquals(List.of("locationId:LOCATION_REQUIRED"), problems(calculated.get("warnings")));
    assertEquals(List.of("locationId:LOCATION_REQUIRED"), errors(post(id(draft))));

    JsonNode stored = ok(200, send("GET", INVOICES + "/" + id(draft), null));
    assertEquals("DRAFT", stored.get("status").asText(), "still a draft: no number was taken");
    assertEquals(0, new BigDecimal("5").compareTo(onHand(beams, STOCK)));
  }

  @Test
  void aDraftRefusesANegativeInventoryQuantityAndALocationThatDoesntSell() throws Exception {
    long beams = product("INVENTORY");
    long service = product("SERVICE");
    // stock comes back through a credit note; a service may still be negative
    assertEquals(List.of("lines[0].quantity:MUST_BE_POSITIVE"), errors(invoice("", line(beams, "-1"),
        line(service, "-1"), line(service, "3"))));
    assertEquals(List.of("locationId:LOCATION_NOT_SELLABLE"),
        errors(invoice(", \"locationId\": " + DEFECTIVE, line(beams, "1"))));
    assertEquals(List.of("locationId:LOCATION_DISABLED"),
        errors(invoice(", \"locationId\": " + DISABLED, line(beams, "1"))));
    // a credit line belongs to a credit note
    assertEquals(List.of("lines[0].creditedLineId:NOT_A_CREDIT_NOTE"),
        errors(invoice("", "{\"productId\": %d, \"quantity\": \"1\", \"creditedLineId\": 1}".formatted(beams))));
  }

  @Test
  void aLocationThatBlocksRefusesTheSaleAndNothingIsWritten() throws Exception {
    long beams = product("INVENTORY");
    opening(beams, BLOCKING, "2", "4");
    long draft = id(ok(201, invoice(", \"locationId\": " + BLOCKING, line(beams, "3"))));

    refused(409, "INSUFFICIENT_STOCK", post(draft));
    assertEquals(0, new BigDecimal("2").compareTo(onHand(beams, BLOCKING)));
    assertEquals(List.of(), ledger(draft));
    assertEquals("DRAFT", ok(200, send("GET", INVOICES + "/" + draft, null)).get("status").asText());
  }

  @Test
  void anIncompleteInventorySetupRefusesBeforeAnyNumber() throws Exception {
    long beams = product("INVENTORY");
    opening(beams, STOCK, "5", "4");
    long draft = id(ok(201, invoice("", line(beams, "1"))));
    JsonNode setup = ok(200, send("QUERY", "/inventory/setup", "{}")).get("data").get(0);
    long cogs = setup.get("cogsAccountId").asLong();
    JsonNode cleared = ok(200, send("PATCH", "/inventory/setup/" + id(setup), "{\"version\": %d, \"cogsAccountId\": null}"
        .formatted(setup.get("version").asLong())));
    try {
      HttpResponse<String> r = post(draft);
      refused(409, "INVENTORY_SETUP_INCOMPLETE", r);
      String detail = MySqlTestStack.json(r).get("detail").asText();
      assertTrue(detail.contains("cogsAccountId") && !detail.contains("inventoryAccountId"), r.body());
      assertEquals("DRAFT", ok(200, send("GET", INVOICES + "/" + draft, null)).get("status").asText());
    } finally {
      ok(200, send("PATCH", "/inventory/setup/" + id(setup), "{\"version\": %d, \"cogsAccountId\": %d}"
          .formatted(cleared.get("version").asLong(), cogs)));
    }
    ok(200, post(draft));
  }

  // ---- credit notes ----

  @Test
  void aCreditNoteBringsStockBackAtTheCostItLeftAt() throws Exception {
    long beams = product("INVENTORY");
    opening(beams, STOCK, "10", "4");
    JsonNode sold = ok(200, post(id(ok(201, invoice("", line(beams, "3"))))));
    long soldLine = id(sold.get("lines").get(0));
    // the average moves on: 7 at 4 and 10 at 10
    opening(beams, STOCK, "10", "10");

    // the credited line gives the product, its description, its net price and the invoice's location
    JsonNode draft = ok(201, creditNote(id(sold), "", "{\"creditedLineId\": %d, \"quantity\": \"2\"}"
        .formatted(soldLine)));
    JsonNode line = draft.get("lines").get(0);
    assertEquals(beams, line.get("productId").asLong());
    assertEquals(sold.get("lines").get(0).get("description").asText(), line.get("description").asText());
    assertAmount("100", line.get("unitPrice"));
    assertTrue(line.get("returnToStock").asBoolean());
    assertEquals(STOCK, draft.get("locationId").asLong());

    JsonNode posted = ok(200, post(id(draft)));
    assertEquals(0, new BigDecimal("19").compareTo(onHand(beams, STOCK)));
    long entry = posted.get("journalEntryId").asLong();
    // back at 4 each, not at today's average: the sale and the return net to zero in cost of goods sold
    assertEquals(amounts("1300", "8", "5000", "-8"), stockLines(entry));
    assertEquals(List.of("SALE_RETURN 2 @1 je" + entry), ledger(id(posted)));
    assertAmount("8", posted.get("lines").get(0).get("costAmount"));
    long returnEntry = posted.get("lines").get(0).get("inventoryEntryId").asLong();
    assertEquals(sold.get("lines").get(0).get("inventoryEntryId").asLong(), uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT applies_to_entry_id FROM inventory_entries WHERE id = ?", rs -> rs.getLong(1), returnEntry))
        .orElseThrow());
  }

  @Test
  void notMoreThanWasSoldComesBackPerLine() throws Exception {
    long beams = product("INVENTORY");
    opening(beams, STOCK, "10", "4");
    JsonNode sold = ok(200, post(id(ok(201, invoice("", line(beams, "3"))))));
    // a RETURN is credited at what was sold: its price is the server's
    String credit = "{\"creditedLineId\": %d, \"quantity\": \"%s\"}";
    long soldLine = id(sold.get("lines").get(0));
    assertEquals(List.of("lines[0].unitPrice:READ_ONLY"), errors(creditNote(id(sold), "",
        "{\"creditedLineId\": %d, \"quantity\": \"1\", \"unitPrice\": \"1\"}".formatted(soldLine))));
    ok(200, post(id(ok(201, creditNote(id(sold), "", credit.formatted(soldLine, "2"))))));

    // one left: two lines of one each are fine on their own, not together
    JsonNode draft = ok(201, creditNote(id(sold), "", credit.formatted(soldLine, "1"), credit.formatted(soldLine,
        "1")));
    JsonNode calculated = ok(200, send("POST", INVOICES + "/" + id(draft) + "/calculate", "{}"));
    assertEquals(List.of("lines[1].quantity:CREDIT_EXCEEDS_SOLD"), problems(calculated.get("warnings")));
    assertEquals(List.of("lines[1].quantity:CREDIT_EXCEEDS_SOLD"), errors(post(id(draft))));
    assertEquals(0, new BigDecimal("9").compareTo(onHand(beams, STOCK)));

    // a credit of money only doesn't count: it brings nothing back, and takes no unit
    JsonNode priceOnly = ok(200, post(id(ok(201, creditNote(id(sold), "",
        "{\"creditedLineId\": %d, \"creditKind\": \"PRICE\", \"quantity\": \"3\", \"unitPrice\": \"5\"}"
            .formatted(soldLine))))));
    assertEquals(Map.of(), stockLines(priceOnly.get("journalEntryId").asLong()));
    assertEquals(List.of(), ledger(id(priceOnly)));
    assertTrue(priceOnly.get("lines").get(0).get("inventoryEntryId").isNull());
    assertFalse(priceOnly.get("lines").get(0).get("returnToStock").asBoolean());
    // the last unit takes what remains of the line: 100 less the 15 of the price credit
    JsonNode last = ok(200, post(id(ok(201, creditNote(id(sold), "", credit.formatted(soldLine, "1"))))));
    assertAmount("85", last.get("lines").get(0).get("lineAmount"));
    assertEquals(0, new BigDecimal("10").compareTo(onHand(beams, STOCK)));
  }

  @Test
  void aLineReturnedInThreeGoesNetsToZeroToTheCent() throws Exception {
    // 3 x 3.33 = 9.99: GST 0.50 and QST 1.00 on the line; recalculating a third would give 0.17 and 0.33 each time
    long service = id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "THIRDS", "name": "Thirds", "type": "SERVICE", "unitAmount": "3.33", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d}""".formatted(cad, unit, category))));
    JsonNode sold = ok(200, post(id(ok(201, invoice("", line(service, "3"))))));
    assertAmount("0.50", sold.get("gstAmount"));
    assertAmount("1.00", sold.get("qstAmount"));
    long soldLine = id(sold.get("lines").get(0));
    String one = "{\"creditedLineId\": %d, \"quantity\": \"1\"}".formatted(soldLine);
    List<String> got = new ArrayList<>();
    JsonNode note = null;
    for (int i = 0; i < 3; i++) {
      note = ok(200, post(id(ok(201, creditNote(id(sold), "", one)))));
      assertEquals("RETURN", note.get("lines").get(0).get("creditKind").asText());
      got.add(note.get("lines").get(0).get("lineAmount").asText() + " " + note.get("gstAmount").asText() + " "
          + note.get("qstAmount").asText());
    }
    // each takes its share of what remains; the last takes exactly what is left
    assertEquals(List.of("3.33 0.17 0.33", "3.33 0.17 0.34", "3.33 0.16 0.33"), got.stream()
        .map(g -> String.join(" ", java.util.Arrays.stream(g.split(" ")).map(a -> new BigDecimal(a).setScale(2)
            .toPlainString()).toList())).toList());
    JsonNode invoice = ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + id(sold), null));
    assertEquals("CANCELLED", invoice.get("status").asText(), "credited in full, to the cent");
    assertAmount(sold.get("total").asText(), invoice.get("creditedTotal"));
    // the snapshot of the last one is what remained of the line's
    long lastLine = id(note.get("lines").get(0));
    assertEquals(List.of("GST 0.1600", "QST 0.3300"), uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT tax_kind, tax FROM sales_invoice_line_taxes WHERE line_id = ? ORDER BY tax_kind""",
        rs -> rs.getString(1) + " " + rs.getBigDecimal(2).toPlainString(), lastLine)));
    // nothing remains: the invoice is no longer creditable
    assertEquals(List.of("creditedInvoiceId:INVOICE_NOT_CREDITABLE"), errors(creditNote(id(sold), "", one)));
  }

  @Test
  void aReturnMayGoToTheDefectiveShelf() throws Exception {
    long beams = product("INVENTORY");
    opening(beams, STOCK, "4", "4");
    JsonNode sold = ok(200, post(id(ok(201, invoice("", line(beams, "2"))))));
    JsonNode posted = ok(200, post(id(ok(201, creditNote(id(sold), ", \"locationId\": " + DEFECTIVE,
        "{\"creditedLineId\": %d, \"quantity\": \"1\"}".formatted(id(sold.get("lines").get(0))))))));
    assertEquals(0, BigDecimal.ONE.compareTo(onHand(beams, DEFECTIVE)));
    assertEquals(amounts("1300", "4", "5000", "-4"), stockLines(posted.get("journalEntryId").asLong()));
  }

  @Test
  void aCreditNoteWithoutALinkComesBackAtTheAverage() throws Exception {
    long beams = product("INVENTORY");
    opening(beams, STOCK, "4", "5");
    JsonNode sold = ok(200, post(id(ok(201, invoice("", line(beams, "1"))))));
    JsonNode goodwill = ok(200, post(id(ok(201, send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "customerId": %d, "invoiceDate": "%s", "lines": [%s]}"""
        .formatted(quebec, DATE, line(beams, "1")))))));
    assertEquals(STOCK, goodwill.get("locationId").asLong(), "a new credit note takes the setup's default");
    assertEquals(amounts("1300", "5", "5000", "-5"), stockLines(goodwill.get("journalEntryId").asLong()));
    assertEquals(0, new BigDecimal("4").compareTo(onHand(beams, STOCK)));
    assertEquals("POSTED", sold.get("status").asText());
  }

  @Test
  void aCreditedLineMustBeALineOfTheInvoiceOfTheSameProduct() throws Exception {
    long beams = product("INVENTORY");
    long boards = product("INVENTORY");
    opening(beams, STOCK, "4", "4");
    opening(boards, STOCK, "4", "4");
    JsonNode first = ok(200, post(id(ok(201, invoice("", line(beams, "1"))))));
    JsonNode second = ok(200, post(id(ok(201, invoice("", line(boards, "1"))))));

    assertEquals(List.of("lines[0].creditedLineId:NOT_A_LINE_OF_THE_INVOICE"), errors(creditNote(id(first), "",
        "{\"creditedLineId\": %d, \"productId\": %d, \"quantity\": \"1\"}".formatted(
            id(second.get("lines").get(0)), boards))));
    assertEquals(List.of("lines[0].creditedLineId:CREDITED_LINE_OTHER_PRODUCT"), errors(creditNote(id(first), "",
        "{\"creditedLineId\": %d, \"productId\": %d, \"quantity\": \"1\"}".formatted(id(first.get("lines").get(0)),
            boards))));
    assertEquals(List.of("lines[0].creditedLineId:CREDITED_INVOICE_REQUIRED"), errors(send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "customerId": %d, "invoiceDate": "%s", "lines": [{"creditedLineId": %d,
         "productId": %d, "quantity": "1"}]}""".formatted(quebec, DATE, id(first.get("lines").get(0)), beams))));
  }

  // ---- the setup ----

  @Test
  void theSetupsDefaultLocationIsEnabledAndSells() throws Exception {
    JsonNode setup = ok(200, send("QUERY", SalesModule.SETUP_PATH, "{}")).get("data").get(0);
    String patch = "{\"version\": %d, \"defaultLocationId\": %d}";
    assertEquals(List.of("defaultLocationId:LOCATION_NOT_SELLABLE"), errors(send("PATCH",
        SalesModule.SETUP_PATH + "/" + id(setup), patch.formatted(setup.get("version").asLong(), DEFECTIVE))));
    assertEquals(List.of("defaultLocationId:LOCATION_DISABLED"), errors(send("PATCH",
        SalesModule.SETUP_PATH + "/" + id(setup), patch.formatted(setup.get("version").asLong(), DISABLED))));
    assertEquals(STOCK, ok(200, send("GET", INVOICES + "/new", null)).get("locationId").asLong());
  }
}
