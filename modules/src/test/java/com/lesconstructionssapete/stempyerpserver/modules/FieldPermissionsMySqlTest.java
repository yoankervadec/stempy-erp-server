package com.lesconstructionssapete.stempyerpserver.modules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.entity.DecimalKind;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;

/**
 * Field permissions in use (docs/ARCHITECTURE.md §16.3): what products cost is
 * one read permission, ItemsApi.COST_READ, on every cost and margin field.
 * A clerk without it works with products and price changes but never sees a
 * cost: not in reads, filters, sorts, writes, a draft's lines, its warnings
 * or the history. A second clerk with it sees them all.
 */
class FieldPermissionsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final long ACME = 2;
  private static final long ADMIN = 2, CLERK = 3, COSTER = 4;
  private static final String CHANGES = "/pricing/price-changes";
  private static final String PRODUCTS = "/masterdata/products";
  private static final List<String> CLERK_PERMISSIONS = List.of("masterdata.product.read",
      "masterdata.product.create", "masterdata.product.update", "pricing.priceChange.read",
      "pricing.priceChange.create", "pricing.priceChange.update", "pricing.price.read", "audit.history.read");

  private static MySqlTestStack stack;
  private static String admin, clerk, coster;
  private static long cad, unit, category;
  private static int products;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(FieldPermissionsMySqlTest.class, AuthSettings.defaults(),
        FieldPermissionsMySqlTest::seed);
    for (String u : List.of("ADMIN", "CLERK", "COSTER")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("ADMIN", PASSWORD);
    clerk = stack.login("CLERK", PASSWORD);
    coster = stack.login("COSTER", PASSWORD);
    cad = stack.idOf("currencies", ACME, "CAD");
    unit = stack.idOf("units_of_measure", ACME, "UN");
    category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"HW\",\"description\":\"Hardware\"}", admin)));
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME");
    seed.user(ADMIN, "ADMIN", "Admin", ACME).user(CLERK, "CLERK", "Clerk", ACME).user(COSTER, "COSTER", "Coster",
        ACME);
    seed.member(ADMIN, ACME).member(CLERK, ACME).member(COSTER, ACME);
    List<String> withCost = new ArrayList<>(CLERK_PERMISSIONS);
    withCost.add(ItemsApi.COST_READ);
    seed.role(ACME, 11, "CLERK", CLERK_PERMISSIONS).role(ACME, 12, "COSTER", withCost);
    seed.administrator(ADMIN, ACME).assign(CLERK, ACME, 11).assign(COSTER, ACME, 12);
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

  private static Map<String, String> fieldErrors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    Map<String, String> out = new TreeMap<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.put(e.get("field").asText(), e.get("code").asText()));
    return out;
  }

  private static long product(String price, String cost) throws Exception {
    products++;
    return id(ok(201, send("POST", PRODUCTS, """
        {"productNo": "P-%d", "name": "Product %d", "unitAmount": "%s", "currencyId": %d, "unitOfMeasureId": %d,
         "productCategoryId": %d, "unitCost": "%s"}""".formatted(products, products, price, cad, unit, category,
        cost), admin)));
  }

  private static JsonNode priceChange(long productId, String newPrice, String token) throws Exception {
    LocalDate date = LocalDate.now(ZoneId.of("America/Toronto")).plusDays(7);
    return ok(201, send("POST", CHANGES, """
        {"effectiveDate": "%s", "description": "Test", "lines": [{"productId": %d, "newPrice": "%s"}]}"""
        .formatted(date, productId, newPrice), token));
  }

  private static void assertAmount(String expected, JsonNode actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(actual.asText())),
        "expected " + expected + ", got " + actual);
  }

  // ---- the rule for future fields ----

  /** A new entity with a unit cost or a margin can't forget the permission. */
  @Test
  void everyCostOrMarginFieldIsHidden() {
    List<String> open = new ArrayList<>();
    for (EntityDefinition<?> def : stack.host().entities().all()) {
      for (Field<?, ?> f : def.fields()) {
        boolean cost = f.decimalKind() == DecimalKind.UNIT_COST
            || f.name().toLowerCase(Locale.ROOT).contains("margin");
        if (cost && f.readPermission() == null) {
          open.add(def.name() + "." + f.name());
        }
      }
    }
    assertEquals(List.of(), open, "give these .readPermission(ItemsApi.COST_READ), or their own");
  }

  // ---- products ----

  @Test
  void aProductsCostIsLeftOutOfReadsForWhoMayNotSeeIt() throws Exception {
    long p = product("10", "6");
    assertFalse(ok(200, send("GET", PRODUCTS + "/" + p, null, clerk)).has("unitCost"));
    assertAmount("6", ok(200, send("GET", PRODUCTS + "/" + p, null, coster)).get("unitCost"));
    JsonNode listed = ok(200, send("QUERY", PRODUCTS, "{\"limit\": 100}", clerk)).get("data");
    listed.forEach(row -> assertFalse(row.has("unitCost"), row.toString()));
    JsonNode fresh = ok(200, send("GET", PRODUCTS + "/new", null, clerk));
    assertFalse(fresh.has("unitCost"));
  }

  @Test
  void itCannotBeFilteredSortedOrWritten() throws Exception {
    product("10", "6");
    assertEquals(Map.of("unitCost", "UNKNOWN_FIELD"), fieldErrors(send("QUERY", PRODUCTS,
        "{\"where\": {\"field\": \"unitCost\", \"op\": \"greaterThan\", \"value\": 5}}", clerk)));
    assertEquals(422, send("QUERY", PRODUCTS, "{\"sort\": [{\"field\": \"unitCost\"}]}", clerk).statusCode());
    assertEquals(200, send("QUERY", PRODUCTS,
        "{\"where\": {\"field\": \"unitCost\", \"op\": \"greaterThan\", \"value\": 5}}", coster).statusCode());
    assertEquals(Map.of("unitCost", "UNKNOWN_FIELD"), fieldErrors(send("POST", PRODUCTS, """
        {"productNo": "CLERK-1", "name": "Clerk's", "unitAmount": "1", "currencyId": %d, "unitOfMeasureId": %d,
         "productCategoryId": %d, "unitCost": "1"}""".formatted(cad, unit, category), clerk)));
  }

  @Test
  void itsChangesAreMaskedInTheHistory() throws Exception {
    long p = product("10", "6");
    ok(200, send("PATCH", PRODUCTS + "/" + p, "{\"version\": 0, \"unitCost\": \"7\"}", admin));
    JsonNode clerks = ok(200, send("GET", PRODUCTS + "/" + p + "/history", null, clerk)).get("data");
    clerks.forEach(item -> {
      JsonNode cost = item.get("changes").get("unitCost");
      if (cost != null) {
        assertTrue(cost.get("masked").asBoolean(), item.toString());
      }
    });
    assertTrue(clerks.get(0).get("changes").has("unitCost"), "the clerk still sees that it changed");
    assertAmount("7", ok(200, send("GET", PRODUCTS + "/" + p + "/history", null, coster)).get("data").get(0)
        .get("changes").get("unitCost").get("new"));
  }

  // ---- price changes ----

  @Test
  void aPriceChangesCostAndMarginAreLeftOutOfItsLines() throws Exception {
    long p = product("10", "8");
    JsonNode change = priceChange(p, "7.5", clerk);
    JsonNode line = change.get("lines").get(0);
    assertFalse(line.has("unitCost"), line.toString());
    assertFalse(line.has("marginPercent"), line.toString());
    assertTrue(line.has("changePercent"));

    // stored all the same, for who may see it
    JsonNode seen = ok(200, send("GET", CHANGES + "/" + id(change), null, coster)).get("lines").get(0);
    assertAmount("8", seen.get("unitCost"));
    assertAmount("-6.67", seen.get("marginPercent"));

    assertEquals(Map.of("lines[0].unitCost", "UNKNOWN_FIELD"), fieldErrors(send("POST", CHANGES, """
        {"effectiveDate": "%s", "lines": [{"productId": %d, "newPrice": "9", "unitCost": "1"}]}"""
        .formatted(LocalDate.now(ZoneId.of("America/Toronto")).plusDays(7), p), clerk)));
  }

  @Test
  void theBelowCostWarningGivesTheCostOnlyToWhoMaySeeIt() throws Exception {
    long p = product("10", "8");
    long change = id(priceChange(p, "7.5", admin));
    JsonNode forClerk = warning(ok(200, send("POST", CHANGES + "/" + change + "/calculate", "{}", clerk)));
    assertFalse(forClerk.has("params") && forClerk.get("params").has("unitCost"), forClerk.toString());
    assertFalse(forClerk.toString().contains("8"), forClerk.toString());
    JsonNode forCoster = warning(ok(200, send("POST", CHANGES + "/" + change + "/calculate", "{}", coster)));
    assertEquals("8", forCoster.get("params").get("unitCost").asText());
  }

  private static JsonNode warning(JsonNode calculated) {
    for (JsonNode w : calculated.get("warnings")) {
      if (w.get("code").asText().equals("BELOW_COST")) {
        return w;
      }
    }
    throw new AssertionError("no BELOW_COST in " + calculated.get("warnings"));
  }

  @Test
  void aDocumentsHistoryMasksItsLinesHiddenFields() throws Exception {
    long p = product("10", "8");
    long q = product("20", "5");
    JsonNode change = priceChange(p, "7.5", admin);
    long lineId = change.get("lines").get(0).get("id").asLong();
    // a line changed (its cost follows the new product), a line added
    ok(200, send("PATCH", PRODUCTS + "/" + p, "{\"version\": 0, \"unitCost\": \"9\"}", admin));
    ok(200, send("PATCH", CHANGES + "/" + id(change), """
        {"version": %d, "lines": [{"id": %d, "newPrice": "7"}, {"productId": %d, "newPrice": "21"}]}"""
        .formatted(change.get("version").asLong(), lineId, q), admin));

    JsonNode history = ok(200, send("GET", CHANGES + "/" + id(change) + "/history", null, clerk)).get("data");
    String all = history.toString();
    assertFalse(all.contains("\"unitCost\":\"") || all.contains("\"unitCost\":{\"old\""), all);
    assertTrue(all.contains("\"unitCost\":{\"masked\":true}"), all);
    assertTrue(all.contains("\"marginPercent\":{\"masked\":true}"), all);
    assertTrue(all.contains("newPrice"), "the rest of the lines is shown: " + all);

    String costers = ok(200, send("GET", CHANGES + "/" + id(change) + "/history", null, coster)).get("data")
        .toString();
    assertFalse(costers.contains("masked"), costers);
  }

  // ---- administration ----

  @Test
  void theCatalogueGroupsPermissionsByResourceAndNamesWhatAFieldPermissionHides() throws Exception {
    JsonNode data = ok(200, send("GET", "/access/permissions", null, admin)).get("data");
    JsonNode cost = null;
    for (JsonNode p : data) {
      if (p.get("name").asText().equals(ItemsApi.COST_READ)) {
        cost = p;
      }
      if (p.get("name").asText().equals("masterdata.product.read")) {
        assertEquals("masterdata.product", p.get("group").asText());
        assertFalse(p.get("field").asBoolean());
        assertEquals(0, p.get("fields").size());
      }
    }
    assertTrue(cost != null, data.toString());
    assertEquals("masterdata.product", cost.get("group").asText());
    assertTrue(cost.get("field").asBoolean());
    Set<String> fields = new TreeSet<>();
    cost.get("fields").forEach(f -> fields.add(f.asText()));
    assertEquals(Set.of("product.unitCost", "priceChangeLine.unitCost", "priceChangeLine.marginPercent",
        "inventoryJournalLine.unitCost", "postedSalesInvoiceLine.costAmount"), fields);
  }
}
