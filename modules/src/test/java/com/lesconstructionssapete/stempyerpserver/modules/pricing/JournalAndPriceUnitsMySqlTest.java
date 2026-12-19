package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfFormats;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentPrint;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Inventory journals, price changes and shelf labels in a product's units
 * (docs/ARCHITECTURE.md §33.15 step 6c) against MySQL. A 2x4x8 stocked by the
 * piece (UN), priced per board foot (16 FBM = 3 UN), also counted by the
 * bundle (1 BDL = 208 UN), costing 4.00 a piece: journal lines in any of its
 * units, the stock unit by default, posted in pieces at the cost converted to
 * them; the unit checked, the unit's decimals not; price change lines and the
 * history per the price unit, the margin against the cost per board foot;
 * shelf labels in the sales unit and the price unit.
 */
class JournalAndPriceUnitsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String JOURNALS = "/inventory/journals";
  private static final String CHANGES = "/pricing/price-changes";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  private static final long U1 = 2;
  private static final long YARD = 1;

  private static MySqlTestStack stack;
  private static String admin;
  private static long cad, un, kg, fbm, bdl, category;
  private static LocalDate today;
  private static int products;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(JournalAndPriceUnitsMySqlTest.class, AuthSettings.defaults(),
        JournalAndPriceUnitsMySqlTest::seed);
    stack.users().setPassword("U1", PASSWORD.toCharArray());
    admin = stack.login("U1", PASSWORD);
    today = LocalDate.now(ZoneId.of("America/Toronto"));
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}".formatted(today.withDayOfYear(1)), admin));
    cad = stack.idOf("currencies", ACME, "CAD");
    un = stack.idOf("units_of_measure", ACME, "UN");
    kg = stack.idOf("units_of_measure", ACME, "KG");
    fbm = id(ok(201, send("POST", "/masterdata/units-of-measure",
        "{\"code\": \"FBM\", \"description\": \"Board foot\", \"decimals\": 2}", admin)));
    bdl = id(ok(201, send("POST", "/masterdata/units-of-measure",
        "{\"code\": \"BDL\", \"description\": \"Bundle\", \"decimals\": 0}", admin)));
    category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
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
    seed.user(U1, "U1", "Admin", ACME).member(U1, ACME).administrator(U1, ACME);
    seed.st().execute("""
        INSERT INTO sites (id, company_id, code, name, kind, created_by, updated_by, version, country_code,
                           is_enabled, created_at, updated_at) VALUES
          (1, 2, 'MILL', 'Sawmill', 'WAREHOUSE', 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 1, 'YARD', 'Yard', 'STOCK', TRUE, 'ALLOW', 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- inventory journals ----

  @Test
  void journalLinesCountInAnyUnitAndPostInTheStockUnit() throws Exception {
    long stud = stud();
    JsonNode journal = ok(201, send("POST", JOURNALS, body(
        line("OPENING", stud, null, "10", "4.00"),
        line("OPENING", stud, bdl, "2", "400.00"),
        line("ADJUSTMENT", stud, fbm, "3", null)), admin));
    JsonNode lines = journal.get("lines");
    // the stock unit by default; each unit's conversion copied onto its line
    assertUnit(lines.get(0), un, "1", "1");
    assertUnit(lines.get(1), bdl, "1", "208");
    assertUnit(lines.get(2), fbm, "16", "3");

    JsonNode posted = ok(200, send("POST", JOURNALS + "/" + id(journal) + "/post", null, admin));
    // 10 + 416 + 0.5625 pieces; 2 bundles at 400.00 each are 416 pieces at 1.923077
    assertAmount("426.5625", onHand(stud));
    JsonNode read = ok(200, send("GET", JOURNALS + "/" + id(journal), null, admin));
    assertAmount("40", read.get("lines").get(0).get("amount"));
    assertAmount("800", read.get("lines").get(1).get("amount"));
    assertEquals("POSTED", read.get("status").asText(), posted.toString());
    assertAmount("416", entryQuantity(read.get("lines").get(1).get("entryId").asLong()));
  }

  @Test
  void aJournalLineKeepsItsUnitsConversionWhileItKeepsItsUnit() throws Exception {
    long stud = stud();
    JsonNode journal = ok(201, send("POST", JOURNALS, body(line("OPENING", stud, bdl, "1", "400")), admin));
    // a conversion changed on the product after the line was made: the line keeps its own
    exec("UPDATE inventory_journal_lines SET stock_quantity = 200 WHERE journal_id = ?", id(journal));
    JsonNode saved = ok(200, send("PATCH", JOURNALS + "/" + id(journal), """
        {"version": %d, "description": "Recount"}""".formatted(journal.get("version").asLong()), admin));
    assertUnit(saved.get("lines").get(0), bdl, "1", "200");
    // changing the unit takes the product's conversion for the new one
    JsonNode line = saved.get("lines").get(0);
    JsonNode changed = ok(200, send("PATCH", JOURNALS + "/" + id(journal), """
        {"version": %d, "lines": [{"id": %d, "unitOfMeasureId": %d}]}""".formatted(
        saved.get("version").asLong(), id(line), fbm), admin));
    assertUnit(changed.get("lines").get(0), fbm, "16", "3");
  }

  @Test
  void aJournalLinesUnitIsOneOfTheProductsButItsDecimalsArentChecked() throws Exception {
    long stud = stud();
    assertEquals(List.of("lines[0].unitOfMeasureId:NOT_A_PRODUCT_UNIT"),
        errors(send("POST", JOURNALS, body(line("OPENING", stud, kg, "1", "1")), admin)));
    // less than 0.0001 of a piece moves nothing
    assertEquals(List.of("lines[0].quantity:ZERO"),
        errors(send("POST", JOURNALS, body(line("OPENING", stud, fbm, "0.0001", "1")), admin)));
    // half a piece, a third of a bundle: journals keep 4 decimals in any unit (decided 2026-12-19)
    long journal = id(ok(201, send("POST", JOURNALS, body(
        line("OPENING", stud, null, "0.5", "4"), line("OPENING", stud, bdl, "0.25", "400")), admin)));
    ok(200, send("POST", JOURNALS + "/" + journal + "/post", null, admin));
    assertAmount("52.5", onHand(stud));
  }

  // ---- price changes and the price history ----

  @Test
  void pricesArePerThePriceUnitAndTheMarginAgainstTheCostConvertedToIt() throws Exception {
    long stud = stud();
    // 4.00 a piece is 0.75 a board foot (4 x 3 / 16)
    JsonNode change = ok(201, send("POST", CHANGES, """
        {"effectiveDate": "%s", "lines": [{"productId": %d, "newPrice": "0.70"}]}""".formatted(today, stud),
        admin));
    JsonNode l = change.get("lines").get(0);
    assertEquals(fbm, l.get("priceUnitId").asLong());
    assertAmount("0.85", l.get("currentPrice"));
    assertAmount("4", l.get("unitCost"));
    assertAmount("-7.14", l.get("marginPercent"));
    JsonNode calculated = ok(200, send("POST", CHANGES + "/" + id(change) + "/calculate", "{}", admin));
    JsonNode warning = calculated.get("warnings").get(0);
    assertEquals("BELOW_COST", warning.get("code").asText(), calculated.toString());
    assertEquals("0.75", warning.get("params").get("unitCost").asText());
    assertEquals("FBM", warning.get("params").get("code").asText());

    // above the cost per board foot, though far below the cost per piece: no warning
    JsonNode above = ok(200, send("POST", CHANGES + "/calculate", """
        {"effectiveDate": "%s", "lines": [{"productId": %d, "newPrice": "0.90"}]}""".formatted(today, stud),
        admin));
    assertAmount("16.67", above.get("document").get("lines").get(0).get("marginPercent"));
    assertTrue(above.get("warnings").isEmpty(), above.toString());

    ok(200, send("POST", CHANGES + "/" + id(change) + "/approve", "", admin));
    JsonNode history = ok(200, send("QUERY", "/pricing/prices", """
        {"where": {"field": "productId", "op": "equals", "value": %d}}""".formatted(stud), admin)).get("data");
    assertEquals(2, history.size(), history.toString());
    history.forEach(p -> assertEquals(fbm, p.get("priceUnitId").asLong(), p.toString()));
  }

  // ---- shelf labels ----

  @Test
  void shelfLabelsShowTheSalesUnitsPriceAndThePriceUnitsWhenTheyDiffer() throws Exception {
    long stud = stud();
    long nails = product("""
        {"productNo": "N-%d", "name": "Nails", "type": "INVENTORY", "unitAmount": "12.00", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}""", un, category);
    JsonNode change = ok(201, send("POST", CHANGES, """
        {"effectiveDate": "%s", "lines": [{"productId": %d, "newPrice": "0.90"},
                                          {"productId": %d, "newPrice": "12.50"}]}"""
        .formatted(today.plusDays(1), stud, nails), admin));
    ok(200, send("POST", CHANGES + "/" + id(change) + "/approve", "", admin));

    var print = new PriceChangeLabelsService(stack.services().get(DocumentEndpoints.class),
        Document.of(PriceChange.DEF).collection(PriceChange.LINES_REL), stack.services().get(ItemsApi.class),
        new UnitOfWorkFactory(stack.dataSource()));
    var language = Language.FR;
    var rc = new RequestContext("print-test", U1, ACME, Set.of("pricing.priceChange.read"), language);
    String body = print.print(rc, id(change), new DocumentPrint.Context(language, new PdfFormats(language),
        stack.services().get(Messages.class), stack.services().get(PdfPages.class), null, "Admin",
        Instant.parse("2026-12-19T15:00:00Z"))).page().bodyHtml();
    // 0.90 a board foot is 4.80 a piece (0.90 x 16 / 3), the piece being what the stud sells by
    assertTrue(body.contains("<div class=\"price\">4,80 $ / UN</div>"), body);
    assertTrue(body.contains("<div class=\"unit-price\">0,90 $ / FBM</div>"), body);
    // one unit for both: the price alone, as before
    assertTrue(body.contains("<div class=\"price\">12,50 $</div>"), body);
    assertEquals(1, body.split("class=\"unit-price\"", -1).length - 1);
  }

  // ---- helpers ----

  /** A 2x4x8: stocked and sold by the piece, priced 0.85 a board foot, 4.00 a piece. */
  private static long stud() throws Exception {
    return product("""
        {"productNo": "S-%d", "name": "2x4x8", "type": "INVENTORY", "unitAmount": "0.85", "unitCost": "4.00",
         "currencyId": %d, "unitOfMeasureId": %d, "priceUnitId": %d, "productCategoryId": %d, "isEnabled": true,
         "units": [{"unitOfMeasureId": %d, "unitQuantity": "16", "stockQuantity": "3"},
                   {"unitOfMeasureId": %d, "unitQuantity": "1", "stockQuantity": "208"}]}""", un, fbm,
        category, fbm, bdl);
  }

  /** A product from a template whose first two holes are its number and currency, then {@code more}. */
  private static long product(String template, Object... more) throws Exception {
    products++;
    List<Object> args = new ArrayList<>(List.of(products, cad));
    args.addAll(List.of(more));
    return id(ok(201, send("POST", "/masterdata/products", template.formatted(args.toArray()), admin)));
  }

  private static String line(String type, long product, Long unit, String quantity, String unitCost) {
    return "{\"lineType\": \"%s\", \"productId\": %d, \"locationId\": %d, \"quantity\": \"%s\"%s%s}".formatted(type,
        product, YARD, quantity, unit == null ? "" : ", \"unitOfMeasureId\": " + unit,
        unitCost == null ? "" : ", \"unitCost\": \"" + unitCost + "\"");
  }

  private static String body(String... lines) {
    return "{\"postingDate\": \"%s\", \"description\": \"Count\", \"lines\": [%s]}".formatted(today,
        String.join(", ", lines));
  }

  private static void assertUnit(JsonNode line, long unit, String unitQuantity, String stockQuantity) {
    assertEquals(unit, line.get("unitOfMeasureId").asLong(), line.toString());
    assertAmount(unitQuantity, line.get("unitQuantity"));
    assertAmount(stockQuantity, line.get("stockQuantity"));
  }

  private static BigDecimal onHand(long product) {
    return new BigDecimal(query("SELECT COALESCE(SUM(on_hand), 0) FROM inventory_balances WHERE product_id = ?",
        product).toString());
  }

  private static BigDecimal entryQuantity(long entryId) {
    return new BigDecimal(query("SELECT quantity FROM inventory_entries WHERE id = ?", entryId).toString());
  }

  private static Object query(String sql, Object... params) {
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

  private static void exec(String sql, Object... params) {
    new UnitOfWorkFactory(stack.dataSource()).run(u -> assertFalse(Jdbc.update(u, sql, params) == 0, sql));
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

  private static void assertAmount(String expected, JsonNode actual) {
    assertAmount(expected, new BigDecimal(actual.asText()));
  }

  private static void assertAmount(String expected, BigDecimal actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(actual), "expected " + expected + ", got " + actual);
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
