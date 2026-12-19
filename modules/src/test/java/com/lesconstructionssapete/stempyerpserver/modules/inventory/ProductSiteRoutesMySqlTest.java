package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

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
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;

/**
 * Products by site (docs/ARCHITECTURE.md §30.13) on the generic routes, against
 * the real schema: one live row per product and site, inventory products only,
 * purchases and transfers, loops refused, sites in use kept.
 *
 * Sites: WH (warehouse), MTL, QC, LAVAL (stores), seeded. Products: one per
 * test, so the tests don't depend on order (transfer chains are per product).
 */
class ProductSiteRoutesMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PATH = "/inventory/product-sites";
  private static final long WH = 1, MTL = 2, QC = 3, LAVAL = 4, OTHER_SITE = 5;
  private static final long SERVICE = 90, OTHER_PRODUCT = 91;

  private static MySqlTestStack stack;
  private static String editor; // U1: every inventory permission in ACME
  private static String other; // U2: every inventory permission in OTHER

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(ProductSiteRoutesMySqlTest.class, AuthSettings.defaults(),
        ProductSiteRoutesMySqlTest::seed);
    for (String u : List.of("U1", "U2")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    editor = stack.login("U1", PASSWORD);
    other = stack.login("U2", PASSWORD);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2, OTHER = 3;
  private static final long U1 = 2, U2 = 3;

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME").company(OTHER, "OTHER");
    seed.user(U1, "U1", "Editor", ACME).user(U2, "U2", "Other editor", OTHER);
    seed.member(U1, ACME).member(U2, OTHER);
    seed.role(ACME, 10, "EDITOR", List.of("inventory.site.read", "inventory.site.delete", "inventory.productSite.read",
        "inventory.productSite.create", "inventory.productSite.update", "inventory.productSite.delete"));
    seed.role(OTHER, 110, "EDITOR",
        List.of("inventory.site.read", "inventory.site.delete", "inventory.productSite.read",
            "inventory.productSite.create", "inventory.productSite.update", "inventory.productSite.delete"));
    seed.assign(U1, ACME, 10).assign(U2, OTHER, 110);
    seed.st().execute(
        """
            INSERT INTO sites (id, company_id, code, name, kind, created_by, updated_by, version, country_code, is_enabled, created_at, updated_at) VALUES
              (1, 2, 'WH', 'Warehouse', 'WAREHOUSE', 1, 1, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 2, 'MTL', 'Montreal', 'STORE', 1, 1, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (3, 2, 'QC', 'Quebec', 'STORE', 1, 1, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (4, 2, 'LAVAL', 'Laval', 'STORE', 1, 1, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (5, 3, 'O-WH', 'Their warehouse', 'WAREHOUSE', 1, 1, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute(
        """
            INSERT INTO product_categories (id, company_id, code, description, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
              (1, 2, 'HW', 'Hardware', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 3, 'HW', 'Hardware', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    StringBuilder products = new StringBuilder("""
        INSERT INTO products (id, company_id, product_no, name, type, unit_of_measure_id, sales_unit_id, price_unit_id, unit_amount, currency_id,
                              product_category_id, created_by, updated_by, version, tax_category_code,
                              costing_method, is_enabled, created_at, updated_at) VALUES """);
    String rest = ", 0, 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())";
    for (int i = 1; i <= 20; i++) {
      products.append("(").append(i).append(", 2, 'P-").append(i).append("', 'Product ").append(i)
          .append("', 'INVENTORY', 1, 1, 1, 1, 1, 1, 1, 1").append(rest).append(", ");
    }
    products.append("(90, 2, 'SVC', 'Installation', 'SERVICE', 1, 1, 1, 1, 1, 1, 1, 1").append(rest).append(", ")
        .append("(91, 3, 'O-1', 'Their product', 'INVENTORY', 1, 1, 1, 1, 1, 2, 1, 1").append(rest);
    seed.st().execute(products.toString());
    seed.productsInBaseUnitAndCurrency(); // the 1s above are placeholders
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
    return stack.send(method, path, body == null ? null : JsonMapperFactory.newObjectMapper().writeValueAsString(body),
        token);
  }

  private static Map<String, Object> row(long productId, long siteId, Object... more) {
    Map<String, Object> body = new HashMap<>(Map.of("productId", productId, "siteId", siteId));
    for (int i = 0; i < more.length; i += 2) {
      if (more[i + 1] == null) {
        body.remove((String) more[i]);
      } else {
        body.put((String) more[i], more[i + 1]);
      }
    }
    return body;
  }

  private static Map<String, Object> transfer(long productId, long siteId, long fromSiteId, Object... more) {
    Map<String, Object> body = row(productId, siteId, more);
    body.put("replenishment", "TRANSFER");
    body.put("replenishedFromSiteId", fromSiteId);
    return body;
  }

  private static JsonNode created(Map<String, Object> body) throws Exception {
    HttpResponse<String> r = send("POST", PATH, body, editor);
    assertEquals(201, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static Map<String, String> fieldErrors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    Map<String, String> out = new HashMap<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.put(e.get("field").asText(), e.get("code").asText()));
    return out;
  }

  // ---- tests ----

  @Test
  void aProductIsBoughtAtASiteUnlessSaidWithItsOwnLeadTimeThere() throws Exception {
    JsonNode form = MySqlTestStack.json(send("GET", PATH + "/new", null, editor));
    assertEquals("PURCHASE", form.get("replenishment").asText());

    JsonNode wh = created(row(1, WH, "leadTimeDays", 21, "expectedRestockDate", "2027-01-15"));
    assertEquals("PURCHASE", wh.get("replenishment").asText());
    assertTrue(wh.get("replenishedFromSiteId").isNull());
    assertEquals(21, wh.get("leadTimeDays").asInt());
    assertEquals("2027-01-15", wh.get("expectedRestockDate").asText());

    // the same product, another site, another lead time
    JsonNode mtl = created(transfer(1, MTL, WH, "leadTimeDays", 2));
    assertEquals("TRANSFER", mtl.get("replenishment").asText());
    assertEquals(WH, mtl.get("replenishedFromSiteId").asLong());
    assertEquals(2, mtl.get("leadTimeDays").asInt());

    assertEquals(Map.of("leadTimeDays", "TOO_LARGE"), fieldErrors(send("POST", PATH,
        row(1, QC, "leadTimeDays", 3651), editor)));
  }

  @Test
  void oneLiveRowPerProductAndSite() throws Exception {
    JsonNode first = created(row(2, WH));
    assertEquals(Map.of("siteId", "PRODUCT_SITE_EXISTS"), fieldErrors(send("POST", PATH, row(2, WH), editor)));
    // product and site are fixed once created
    assertEquals(422, send("PATCH", PATH + "/" + first.get("id").asLong(),
        Map.of("version", 0, "siteId", MTL), editor).statusCode());
    // once deleted, the pair is free again
    assertEquals(204, send("DELETE", PATH + "/" + first.get("id").asLong() + "?version=0", null, editor)
        .statusCode());
    created(row(2, WH));
  }

  @Test
  void onlyAnInventoryProductOfTheCompany() throws Exception {
    assertEquals(Map.of("productId", "NOT_AN_INVENTORY_PRODUCT"),
        fieldErrors(send("POST", PATH, row(SERVICE, WH), editor)));
    assertEquals(Map.of("productId", "INVALID_REFERENCE"),
        fieldErrors(send("POST", PATH, row(OTHER_PRODUCT, WH), editor)));
    assertEquals(Map.of("siteId", "INVALID_REFERENCE"),
        fieldErrors(send("POST", PATH, row(3, OTHER_SITE), editor)));
    assertEquals(Map.of("productId", "REQUIRED", "siteId", "REQUIRED"),
        fieldErrors(send("POST", PATH, Map.of("leadTimeDays", 3), editor)));
  }

  @Test
  void aTransferComesFromAnotherSiteAndAPurchaseFromNone() throws Exception {
    assertEquals(Map.of("replenishedFromSiteId", "REQUIRED"),
        fieldErrors(send("POST", PATH, row(4, MTL, "replenishment", "TRANSFER"), editor)));
    assertEquals(Map.of("replenishedFromSiteId", "SAME_SITE"),
        fieldErrors(send("POST", PATH, transfer(4, MTL, MTL), editor)));
    assertEquals(Map.of("replenishedFromSiteId", "NOT_A_TRANSFER"),
        fieldErrors(send("POST", PATH, row(4, MTL, "replenishedFromSiteId", WH), editor)));
    assertEquals(Map.of("replenishedFromSiteId", "INVALID_REFERENCE"),
        fieldErrors(send("POST", PATH, transfer(4, MTL, OTHER_SITE), editor)));

    // switching to a purchase clears the source in the same PATCH
    long id = created(transfer(4, MTL, WH)).get("id").asLong();
    assertEquals(Map.of("replenishedFromSiteId", "NOT_A_TRANSFER"), fieldErrors(send("PATCH", PATH + "/" + id,
        Map.of("version", 0, "replenishment", "PURCHASE"), editor)));
    HashMap<String, Object> toPurchase = new HashMap<>(Map.of("version", 0, "replenishment", "PURCHASE"));
    toPurchase.put("replenishedFromSiteId", null);
    HttpResponse<String> r = send("PATCH", PATH + "/" + id, toPurchase, editor);
    assertEquals(200, r.statusCode(), r.body());
    assertTrue(MySqlTestStack.json(r).get("replenishedFromSiteId").isNull());
  }

  @Test
  void sitesNeverReplenishEachOtherInALoop() throws Exception {
    created(transfer(5, MTL, WH)); // MTL <- WH
    created(transfer(5, QC, MTL)); // QC <- MTL <- WH
    assertEquals(Map.of("replenishedFromSiteId", "REPLENISHMENT_CYCLE"),
        fieldErrors(send("POST", PATH, transfer(5, WH, QC), editor))); // WH <- QC would close it
    long wh = created(row(5, WH)).get("id").asLong(); // WH buys: the chain ends
    created(transfer(5, LAVAL, QC)); // LAVAL <- QC <- MTL <- WH

    // an update can't close a loop either: WH <- LAVAL
    assertEquals(Map.of("replenishedFromSiteId", "REPLENISHMENT_CYCLE"), fieldErrors(send("PATCH", PATH + "/" + wh,
        Map.of("version", 0, "replenishment", "TRANSFER", "replenishedFromSiteId", LAVAL), editor)));

    // each product has its own chain: another product's WH may come from QC
    created(transfer(6, WH, QC));
  }

  @Test
  void aSiteAProductIsReplenishedAtOrFromCannotBeDeleted() throws Exception {
    long id = created(transfer(7, LAVAL, QC)).get("id").asLong();
    for (long site : List.of(LAVAL, QC)) {
      JsonNode row = MySqlTestStack.json(send("GET", "/inventory/sites/" + site, null, editor));
      assertFalse(row.get("_meta").get("can").get("delete").asBoolean(), "site " + site);
    }
    assertEquals(409, send("DELETE", "/inventory/sites/" + QC + "?version=0", null, editor).statusCode());
    assertEquals(204, send("DELETE", PATH + "/" + id + "?version=0", null, editor).statusCode());
  }

  @Test
  void anotherCompanysRowsAreNotFound() throws Exception {
    long id = created(row(8, WH)).get("id").asLong();
    assertEquals(404, send("GET", PATH + "/" + id, null, other).statusCode());
  }
}
