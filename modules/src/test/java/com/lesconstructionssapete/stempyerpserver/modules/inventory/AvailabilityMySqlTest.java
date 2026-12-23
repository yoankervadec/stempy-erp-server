package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Availability;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.AvailabilityRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.EtaSource;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteAvailability;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Availability and the ETA (docs/ARCHITECTURE.md §30.5, §30.6, §30.11 step
 * 4) over HTTP and through InventoryApi, against the real schema.
 *
 * Sites of ACME: 1 WH (warehouse), 2 MTL and 3 QC (stores), 4 OLD (disabled).
 * MTL holds MTL-STOCK, MTL-FLOOR (sellable), MTL-DEF (defective, not
 * sellable) and MTL-OLD (disabled). OTHER has a site and a
 * product.
 *
 * Stock (balances written directly; the ledger isn't what is read): DRILL
 * 10 at WH; 3 (1 reserved) at MTL-STOCK, 1 at MTL-FLOOR, 5 at MTL-DEF, 4 at
 * MTL-OLD. BITS 1 at WH. SAW -2 at QC (sold below zero), no product site.
 *
 * Product sites: DRILL bought at WH (21 days), brought to MTL (2 days) and
 * QC (3 days) from WH. BITS bought at WH (14 days, restock expected on the
 * 10th), brought to MTL from WH (2 days).
 *
 * The admin's work date is 2026-12-01; U2 has no inventory permission, U3
 * reads availability only.
 */
class AvailabilityMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PATH = AvailabilityController.PATH;
  private static final long WH = 1, MTL = 2, QC = 3, OLD = 4, OTHER_SITE = 5;
  private static final long DRILL = 1, BITS = 2, SAW = 3, SERVICE = 90, OTHER_PRODUCT = 91;
  private static final LocalDate WORK = LocalDate.of(2026, 12, 1);

  private static MySqlTestStack stack;
  private static String admin;
  private static String nobody;
  private static String cashier;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(AvailabilityMySqlTest.class, AuthSettings.defaults(), AvailabilityMySqlTest::seed);
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    nobody = stack.login("U2", PASSWORD);
    cashier = stack.login("U3", PASSWORD);
    ok(200, stack.send("PATCH", "/auth/me", "{\"workDate\": \"" + WORK + "\"}", admin));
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
  private static final long U1 = 2, U2 = 3, U3 = 4;

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME").company(OTHER, "OTHER");
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Nobody", ACME).user(U3, "U3", "Cashier", ACME);
    seed.member(U1, ACME).member(U2, ACME).member(U3, ACME);
    seed.role(ACME, 11, "CASHIER", List.of("inventory.availability.read"));
    seed.administrator(U1, ACME).assign(U3, ACME, 11);
    seed.st().execute(
        """
            INSERT INTO sites (id, company_id, code, name, kind, is_enabled, created_by, updated_by, version, country_code, created_at, updated_at) VALUES
              (1, 2, 'WH', 'Warehouse', 'WAREHOUSE', TRUE, 2, 2, 0, 'CA', UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 2, 'MTL', 'Montreal', 'STORE', TRUE, 2, 2, 0, 'CA', UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (3, 2, 'QC', 'Quebec', 'STORE', TRUE, 2, 2, 0, 'CA', UTC_TIMESTAMP(), UTC_TIMESTAMP()), (4, 2, 'OLD', 'Closed store', 'STORE', FALSE, 2, 2, 0, 'CA', UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (5, 3, 'O-WH', 'Their warehouse', 'WAREHOUSE', TRUE, 2, 2, 0, 'CA', UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, is_enabled,
                               created_by, updated_by, version, created_at, updated_at) VALUES
          (1, 2, 1, 'WH-STOCK', 'Stock', 'STOCK', TRUE, TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (2, 2, 2, 'MTL-STOCK', 'Stock', 'STOCK', TRUE, TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (3, 2, 2, 'MTL-FLOOR', 'Floor', 'DISPLAY', TRUE, TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (4, 2, 2, 'MTL-DEF', 'Defective', 'DEFECTIVE', FALSE, TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (5, 2, 2, 'MTL-OLD', 'Old shelf', 'STOCK', TRUE, FALSE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (6, 2, 3, 'QC-STOCK', 'Stock', 'STOCK', TRUE, TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (7, 2, 4, 'OLD-STOCK', 'Stock', 'STOCK', TRUE, TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (8, 3, 5, 'O-STOCK', 'Their stock', 'STOCK', TRUE, TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute(
        """
            INSERT INTO product_categories (id, company_id, code, description, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
              (1, 2, 'HW', 'Hardware', 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 3, 'X', 'Theirs', 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute(
        """
            INSERT INTO products (id, company_id, product_no, name, type, unit_of_measure_id, sales_unit_id, price_unit_id, unit_amount, currency_id,
                                  product_category_id, created_by, updated_by, version, tax_category_code, costing_method, is_enabled, created_at, updated_at) VALUES
              (1, 2, 'DRILL', 'Drill', 'INVENTORY', 1, 1, 1, 1, 1, 1, 2, 2, 0, 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (2, 2, 'BITS', 'Bits', 'INVENTORY', 1, 1, 1, 1, 1, 1, 2, 2, 0, 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (3, 2, 'SAW', 'Saw', 'INVENTORY', 1, 1, 1, 1, 1, 1, 2, 2, 0, 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (90, 2, 'SVC', 'Installation', 'SERVICE', 1, 1, 1, 1, 1, 1, 2, 2, 0, 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (91, 3, 'O-1', 'Their product', 'INVENTORY', 1, 1, 1, 1, 1, 2, 2, 2, 0, 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.productsInBaseUnitAndCurrency(); // the 1s above are placeholders
    seed.st().execute(
        """
            INSERT INTO inventory_balances (company_id, product_id, location_id, on_hand, reserved, open_entry_ids, value, average_cost, version, updated_at, created_at, created_by)
            VALUES (2, 1, 1, 10, 0, JSON_ARRAY(), 100, 10, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), 2), (2, 1, 2, 3, 1, JSON_ARRAY(), 30, 10, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), 2), (2, 1, 3, 1, 0, JSON_ARRAY(), 10, 10, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), 2), (2, 1, 4, 5, 0, JSON_ARRAY(), 50, 10, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), 2),
              (2, 1, 5, 4, 0, JSON_ARRAY(), 40, 10, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), 2), (2, 2, 1, 1, 0, JSON_ARRAY(), 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), 2), (2, 3, 6, -2, 0, JSON_ARRAY(), -20, 10, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), 2)""");
    seed.st().execute(
        """
            INSERT INTO product_sites (company_id, product_id, site_id, replenishment, replenished_from_site_id,
                                       lead_time_days, expected_restock_date, created_by, updated_by, version, created_at, updated_at, is_enabled) VALUES
              (2, 1, 1, 'PURCHASE', NULL, 21, NULL, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE), (2, 1, 2, 'TRANSFER', 1, 2, NULL, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE),
              (2, 1, 3, 'TRANSFER', 1, 3, NULL, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE),
              (2, 2, 1, 'PURCHASE', NULL, 14, '2026-12-10', 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE), (2, 2, 2, 'TRANSFER', 1, 2, NULL, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE)""");
  }

  // ---- helpers ----

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static HttpResponse<String> get(String query, String token) throws Exception {
    return stack.send("GET", PATH + "?" + query, null, token);
  }

  /** The rows, keyed "PRODUCT@SITE". */
  private static Map<String, JsonNode> rows(String query) throws Exception {
    JsonNode body = ok(200, get(query, admin));
    assertEquals(WORK.toString(), body.get("workDate").asText());
    Map<String, JsonNode> out = new TreeMap<>();
    body.get("data").forEach(r -> out.put(r.get("productNo").asText() + "@" + r.get("siteCode").asText(), r));
    return out;
  }

  private static Map<String, String> fieldErrors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    Map<String, String> out = new TreeMap<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.put(e.get("field").asText(), e.get("code").asText()));
    return out;
  }

  private static void assertQuantity(String expected, JsonNode actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(actual.asText())),
        () -> "expected " + expected + ", got " + actual);
  }

  // ---- tests ----

  @Test
  void aSiteHasWhatItsEnabledSellableLocationsHold() throws Exception {
    JsonNode drill = rows("productIds=" + DRILL + "&siteId=" + MTL).get("DRILL@MTL");
    // stock 3 + floor 1; not the defective shelf, not the disabled one
    assertQuantity("4", drill.get("onHand"));
    assertQuantity("1", drill.get("reserved"));
    assertQuantity("3", drill.get("available"));
    assertQuantity("0", drill.get("incoming"));
    assertQuantity("1", drill.get("quantity"));
    assertTrue(drill.get("isAvailable").asBoolean());
    assertTrue(drill.get("eta").isNull());
    assertEquals("4", drill.get("onHand").asText()); // no trailing zeros

    JsonNode three = rows("productIds=" + DRILL + "&siteId=" + MTL + "&quantity=3").get("DRILL@MTL");
    assertTrue(three.get("isAvailable").asBoolean());
  }

  @Test
  void shortAtAStoreComesFromTheWarehouse() throws Exception {
    JsonNode drill = rows("productIds=" + DRILL + "&siteId=" + MTL + "&quantity=5").get("DRILL@MTL");
    assertFalse(drill.get("isAvailable").asBoolean());
    JsonNode eta = drill.get("eta");
    assertEquals("2026-12-03", eta.get("date").asText()); // the warehouse has 10: the 2-day trip
    assertEquals("TRANSFER", eta.get("source").asText());
    assertEquals(WH, eta.get("fromSiteId").asLong());
    assertEquals("WH", eta.get("fromSiteCode").asText());

    // more than the warehouse has: it buys (21 days), then the trip
    JsonNode twelve = rows("productIds=" + DRILL + "&siteId=" + MTL + "&quantity=12").get("DRILL@MTL").get("eta");
    assertEquals("2026-12-24", twelve.get("date").asText());
    assertEquals("TRANSFER", twelve.get("source").asText());

    // at the warehouse itself: its purchase lead time
    JsonNode atWh = rows("productIds=" + DRILL + "&siteId=" + WH + "&quantity=12").get("DRILL@WH").get("eta");
    assertEquals("2026-12-22", atWh.get("date").asText());
    assertEquals("LEAD_TIME", atWh.get("source").asText());
    assertTrue(atWh.get("fromSiteId").isNull());
  }

  @Test
  void everyEnabledSiteWithoutASite() throws Exception {
    Map<String, JsonNode> rows = rows("productIds=" + DRILL + "," + BITS + "&quantity=2");
    assertEquals(Set.of("DRILL@MTL", "DRILL@QC", "DRILL@WH", "BITS@MTL", "BITS@QC", "BITS@WH"), rows.keySet());
    // in the request's order, then by site code
    JsonNode data = ok(200, get("productIds=" + BITS + "," + DRILL, admin)).get("data");
    List<String> order = new ArrayList<>();
    data.forEach(r -> order.add(r.get("productNo").asText() + "@" + r.get("siteCode").asText()));
    assertEquals(List.of("BITS@MTL", "BITS@QC", "BITS@WH", "DRILL@MTL", "DRILL@QC", "DRILL@WH"), order);

    assertTrue(rows.get("DRILL@WH").get("isAvailable").asBoolean());
    assertEquals("2026-12-04", rows.get("DRILL@QC").get("eta").get("date").asText()); // nothing there: 3 days
    // BITS: the warehouse has 1 of 2 and was told the 10th; then the trip to MTL
    assertEquals("2026-12-10", rows.get("BITS@WH").get("eta").get("date").asText());
    assertEquals("MANUAL", rows.get("BITS@WH").get("eta").get("source").asText());
    assertEquals("2026-12-12", rows.get("BITS@MTL").get("eta").get("date").asText());
    assertEquals("TRANSFER", rows.get("BITS@MTL").get("eta").get("source").asText());
    // no product site at QC: nothing says
    assertFalse(rows.get("BITS@QC").get("isAvailable").asBoolean());
    assertTrue(rows.get("BITS@QC").get("eta").isNull());

    // one of BITS: the warehouse has it, 2 days to MTL
    assertEquals("2026-12-03", rows("productIds=" + BITS + "&siteId=" + MTL).get("BITS@MTL")
        .get("eta").get("date").asText());
  }

  @Test
  void stockSoldBelowZeroIsAvailableBelowZero() throws Exception {
    JsonNode saw = rows("productIds=" + SAW + "&siteId=" + QC).get("SAW@QC");
    assertQuantity("-2", saw.get("onHand"));
    assertQuantity("-2", saw.get("available"));
    assertFalse(saw.get("isAvailable").asBoolean());
    assertTrue(saw.get("eta").isNull());
  }

  @Test
  void aDisabledSiteIsAnsweredWhenAskedFor() throws Exception {
    assertFalse(rows("productIds=" + DRILL).containsKey("DRILL@OLD"));
    JsonNode old = rows("productIds=" + DRILL + "&siteId=" + OLD).get("DRILL@OLD");
    assertQuantity("0", old.get("onHand"));
    assertFalse(old.get("isAvailable").asBoolean());
  }

  @Test
  void whatTheQueryRefuses() throws Exception {
    assertEquals(Map.of("productIds", "REQUIRED"), fieldErrors(get("siteId=" + MTL, admin)));
    assertEquals(Map.of("productIds[1]", "DUPLICATE_PRODUCT"), fieldErrors(get("productIds=1,1", admin)));
    assertEquals(Map.of("productIds[0]", "NOT_AN_INVENTORY_PRODUCT", "productIds[1]", "NOT_FOUND",
        "productIds[2]", "NOT_FOUND"),
        fieldErrors(get("productIds=" + SERVICE + "," + OTHER_PRODUCT + ",999", admin)));
    assertEquals(Map.of("siteId", "NOT_FOUND"), fieldErrors(get("productIds=1&siteId=" + OTHER_SITE, admin)));
    assertEquals(Map.of("quantity", "MUST_BE_POSITIVE"), fieldErrors(get("productIds=1&quantity=0", admin)));
    assertEquals(Set.of("quantity"), fieldErrors(get("productIds=1&quantity=1.23456", admin)).keySet());
    // repeated or comma-separated
    assertEquals(2, ok(200, get("productIds=1&productIds=2&siteId=" + MTL, admin)).get("data").size());
    for (String bad : List.of("productIds=drill", "productIds=1&siteId=x", "productIds=1&quantity=two")) {
      HttpResponse<String> r = get(bad, admin);
      assertEquals(400, r.statusCode(), r.body());
      assertEquals("INVALID_PARAMETER", MySqlTestStack.json(r).get("code").asText());
    }
  }

  @Test
  void readingAvailabilityNeedsItsPermission() throws Exception {
    assertEquals(403, get("productIds=1", nobody).statusCode());
    JsonNode data = ok(200, get("productIds=1&siteId=" + MTL, cashier)).get("data");
    assertQuantity("3", data.get(0).get("available"));
  }

  @Test
  void theApiTakesAQuantityPerProduct() {
    InventoryApi inventory = stack.services().get(InventoryApi.class);
    UnitOfWorkFactory uow = stack.uowFactory();
    RequestContext rc = new RequestContext("test", U1, ACME, Set.of(), Language.DEFAULT, ZoneOffset.UTC, ZoneOffset.UTC,
        WORK, null);
    Availability a = uow.executeReadOnly(u -> inventory.availability(u, rc, AvailabilityRequest.at(MTL)
        .product(DRILL, new BigDecimal("2")).product(BITS, new BigDecimal("1"))));
    assertEquals(WORK, a.workDate());
    assertEquals(2, a.rows().size());
    SiteAvailability drill = a.rows().get(0);
    assertTrue(drill.isAvailable());
    SiteAvailability bits = a.rows().get(1);
    assertFalse(bits.isAvailable());
    assertEquals(EtaSource.TRANSFER, bits.eta().source());
    assertEquals(WORK.plusDays(2), bits.eta().date());

    ValidationFailedException e = assertThrows(ValidationFailedException.class,
        () -> uow.executeReadOnly(u -> inventory.availability(u, rc, AvailabilityRequest.at(null)
            .product(DRILL, BigDecimal.ZERO).product(BITS, new BigDecimal("-1")))));
    assertEquals(List.of("products[0].quantity:MUST_BE_POSITIVE", "products[1].quantity:MUST_BE_POSITIVE"),
        e.fieldErrors().stream().map(f -> f.field() + ":" + f.code()).toList());
    ValidationFailedException none = assertThrows(ValidationFailedException.class,
        () -> uow.executeReadOnly(u -> inventory.availability(u, rc, AvailabilityRequest.at(null))));
    assertEquals("products", none.fieldErrors().get(0).field());
  }
}
