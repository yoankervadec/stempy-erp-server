package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.EntryType;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Movement;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostedMovement;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostingRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostingResult;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The ledger and the balances (docs/ARCHITECTURE.md §30.4, §30.7) through
 * InventoryApi, against the real schema: costs, returns, stock below zero and
 * the locations' policies, what a posting refuses, the products and locations
 * the ledger keeps, the balances against the ledger, and postings at once.
 *
 * Locations of ACME: 1 WH-STOCK (no policy of its own: warns), 2 MTL-FLOOR
 * (ALLOW), 3 MTL-DEF (BLOCK), 4 OLD (disabled); 5 is OTHER's. Products: P-1 to
 * P-40 with no fallback cost, one per test; 50 with a fallback of 2.50; 90 a
 * service; 91 OTHER's.
 */
class InventoryPostingMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final long ACME = 2;
  private static final long OTHER = 3;
  private static final long U1 = 2;
  private static final long U2 = 3;
  private static final long WH = 1, FLOOR = 2, DEFECTIVE = 3, DISABLED = 4, OTHER_LOCATION = 5;
  private static final long WITH_FALLBACK = 50, SERVICE = 90, OTHER_PRODUCT = 91;
  private static final LocalDate DATE = LocalDate.of(2026, 12, 5);

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static InventoryApi inventory;
  private static String admin;
  private static final RequestContext RC = new RequestContext("test", U1, ACME, Set.of());

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(InventoryPostingMySqlTest.class, AuthSettings.defaults(),
        InventoryPostingMySqlTest::seed);
    stack.users().setPassword("U1", PASSWORD.toCharArray());
    admin = stack.login("U1", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());
    inventory = stack.services().get(InventoryApi.class);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME").company(OTHER, "OTHER");
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Other", OTHER);
    seed.member(U1, ACME).member(U2, OTHER);
    seed.allPermissionsRole(ACME, 10, "ADMIN").assign(U1, ACME, 10);
    seed.st().execute(
        """
            INSERT INTO sites (id, company_id, code, name, kind, created_by, updated_by, version, country_code, is_enabled, created_at, updated_at) VALUES
              (1, 2, 'WH', 'Warehouse', 'WAREHOUSE', 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 2, 'MTL', 'Montreal', 'STORE', 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (3, 3, 'O-WH', 'Their warehouse', 'WAREHOUSE', 3, 3, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute(
        """
            INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                                   is_enabled, created_by, updated_by, version, created_at, updated_at) VALUES
              (1, 2, 1, 'WH-STOCK', 'Stock', 'STOCK', TRUE, NULL, TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (2, 2, 2, 'MTL-FLOOR', 'Floor', 'DISPLAY', TRUE, 'ALLOW', TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (3, 2, 2, 'MTL-DEF', 'Defective', 'DEFECTIVE', FALSE, 'BLOCK', TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (4, 2, 2, 'OLD', 'Old shelf', 'STOCK', TRUE, NULL, FALSE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (5, 3, 3, 'O-STOCK', 'Their stock', 'STOCK', TRUE, NULL, TRUE, 3, 3, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute(
        """
            INSERT INTO product_categories (id, company_id, code, description, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
              (1, 2, 'HW', 'Hardware', 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 3, 'HW', 'Hardware', 3, 3, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    StringBuilder products = new StringBuilder("""
        INSERT INTO products (id, company_id, product_no, name, type, unit_cost, unit_of_measure_id, sales_unit_id, price_unit_id,
                              unit_amount,
                              currency_id, product_category_id, created_by, updated_by, version, tax_category_code,
                              costing_method, is_enabled, created_at, updated_at) VALUES """);
    String rest = ", 0, 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())";
    // unit, amount 1, currency: each company's own UN and CAD (the base profile's)
    long acmeUnit = seed.idOf("units_of_measure", ACME, "UN");
    long otherUnit = seed.idOf("units_of_measure", OTHER, "UN");
    String acme = acmeUnit + ", " + acmeUnit + ", " + acmeUnit + ", 1, " + seed.idOf("currencies", ACME, "CAD");
    String other = otherUnit + ", " + otherUnit + ", " + otherUnit + ", 1, " + seed.idOf("currencies", OTHER, "CAD");
    for (int i = 1; i <= 40; i++) {
      products.append("(").append(i).append(", 2, 'P-").append(i).append("', 'Product ").append(i)
          .append("', 'INVENTORY', NULL, ").append(acme).append(", 1, 2, 2").append(rest).append(", ");
    }
    products.append("(50, 2, 'P-50', 'With a cost', 'INVENTORY', 2.5, ").append(acme).append(", 1, 2, 2")
        .append(rest).append(", ")
        .append("(90, 2, 'SVC', 'Installation', 'SERVICE', NULL, ").append(acme).append(", 1, 2, 2").append(rest)
        .append(", ")
        .append("(91, 3, 'O-1', 'Their product', 'INVENTORY', NULL, ").append(other).append(", 2, 3, 3").append(rest);
    seed.st().execute(products.toString());
  }

  // ---- helpers ----

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  private static void assertAmount(String expected, BigDecimal actual) {
    assertEquals(0, d(expected).compareTo(actual), () -> "expected " + expected + ", got " + actual);
  }

  private static Movement in(EntryType type, long product, long location, String quantity, String unitCost) {
    Movement m = Movement.of(type, product, location, d(quantity));
    return unitCost == null ? m : m.unitCost(d(unitCost));
  }

  private static Movement out(EntryType type, long product, long location, String quantity) {
    return Movement.of(type, product, location, d(quantity).negate());
  }

  private static PostingResult post(Movement... movements) {
    PostingRequest r = PostingRequest.of(DATE, "test", null, "T-1");
    for (Movement m : movements) {
      r = r.movement(m);
    }
    PostingRequest request = r;
    return uow.execute(u -> inventory.post(u, RC, request));
  }

  private static PostedMovement postOne(Movement m) {
    return post(m).movements().get(0);
  }

  private record Balance(BigDecimal onHand, BigDecimal value, BigDecimal averageCost) {
  }

  private static Balance balance(long product, long location) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, """
        SELECT on_hand, value, average_cost FROM inventory_balances WHERE product_id = ? AND location_id = ?""",
        rs -> new Balance(rs.getBigDecimal("on_hand"), rs.getBigDecimal("value"), rs.getBigDecimal("average_cost")),
        product, location).orElse(new Balance(BigDecimal.ZERO, BigDecimal.ZERO, null)));
  }

  private static long entries(long product) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT COUNT(*) AS n FROM inventory_entries WHERE product_id = ?", rs -> rs.getLong("n"), product)
        .orElseThrow());
  }

  private static Map<String, String> fieldErrors(Movement... movements) {
    ValidationFailedException e = assertThrows(ValidationFailedException.class, () -> post(movements));
    Map<String, String> out = new HashMap<>();
    for (FieldError fe : e.fieldErrors()) {
      out.put(fe.field(), fe.code());
    }
    return out;
  }

  // ---- costs ----

  @Test
  void stockGoesOutAtTheAverageOfWhatCameIn() {
    PostingResult r = post(in(EntryType.OPENING, 1, WH, "10", "4"), in(EntryType.POSITIVE_ADJ, 1, WH, "10", "5"),
        out(EntryType.SALE, 1, WH, "4"));
    assertTrue(r.warnings().isEmpty());
    assertAmount("40.00", r.movements().get(0).cost());
    assertAmount("50.00", r.movements().get(1).cost());
    PostedMovement sale = r.movements().get(2);
    assertAmount("-18.00", sale.cost());
    assertAmount("-4", sale.quantity());
    assertFalse(sale.whileNegative());

    Balance b = balance(1, WH);
    assertAmount("16", b.onHand());
    assertAmount("72.00", b.value());
    assertAmount("4.5", b.averageCost());

    // what the ledger says: one entry per movement, in order, each with its DIRECT
    // value
    List<String> ledger = uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT e.entry_type, e.quantity, v.kind, v.cost_amount, e.source_type, e.source_no, e.created_by
        FROM inventory_entries e JOIN inventory_value_entries v ON v.entry_id = e.id
        WHERE e.product_id = 1 ORDER BY e.id""",
        rs -> rs.getString(1) + " " + rs.getBigDecimal(2).stripTrailingZeros().toPlainString() + " "
            + rs.getString(3) + " " + rs.getBigDecimal(4).toPlainString() + " " + rs.getString(5) + " "
            + rs.getString(6) + " " + rs.getLong(7)));
    assertEquals(List.of("OPENING 10 DIRECT 40.0000 test T-1 2", "POSITIVE_ADJ 10 DIRECT 50.0000 test T-1 2",
        "SALE -4 DIRECT -18.0000 test T-1 2"), ledger);
  }

  @Test
  void incomingStockWithNoCostOfItsOwnComesInAtTheAverage() {
    post(in(EntryType.OPENING, 2, WH, "4", "2.50"));
    assertAmount("5.00", postOne(in(EntryType.POSITIVE_ADJ, 2, WH, "2", null)).cost());
    // at a location that never had it: the product's fallback
    assertAmount("7.50", postOne(in(EntryType.POSITIVE_ADJ, WITH_FALLBACK, FLOOR, "3", null)).cost());
    // with neither
    ConflictException e = assertThrows(ConflictException.class,
        () -> post(in(EntryType.POSITIVE_ADJ, 3, WH, "1", null)));
    assertEquals("NO_COST", e.code());
    assertEquals(0, entries(3));
  }

  @Test
  void emptyingALocationLeavesNoValueBehind() {
    post(in(EntryType.OPENING, 4, WH, "3", "3.333333"));
    assertAmount("10.00", balance(4, WH).value());
    PostingResult r = post(out(EntryType.SALE, 4, WH, "1"), out(EntryType.SALE, 4, WH, "1"),
        out(EntryType.SALE, 4, WH, "1"));
    assertAmount("-3.33", r.movements().get(0).cost());
    assertAmount("-3.33", r.movements().get(1).cost());
    assertAmount("-3.34", r.movements().get(2).cost());
    assertAmount("0", balance(4, WH).onHand());
    assertAmount("0", balance(4, WH).value());
  }

  // ---- returns ----

  @Test
  void aReturnComesBackAtWhatItWentOutAt() {
    post(in(EntryType.OPENING, 5, WH, "10", "4"));
    PostedMovement sale = postOne(out(EntryType.SALE, 5, WH, "5"));
    assertAmount("-20.00", sale.cost());
    post(in(EntryType.POSITIVE_ADJ, 5, WH, "10", "10")); // average now (20 + 100) / 15 = 8

    // part of it: its unit cost, not today's average
    assertAmount("8.00", postOne(in(EntryType.SALE_RETURN, 5, WH, "2", null).appliesTo(sale.entryId())).cost());
    // all of it: exactly what it cost
    assertAmount("20.00", postOne(in(EntryType.SALE_RETURN, 5, WH, "5", null).appliesTo(sale.entryId())).cost());
    // a return with no entry: the average, which those two returns at 4 brought
    // down to 148.00 / 22
    assertAmount("6.73", postOne(in(EntryType.SALE_RETURN, 5, WH, "1", null)).cost());

    assertEquals(Map.of("movements[0].quantity", "MORE_THAN_ENTRY"),
        fieldErrors(in(EntryType.SALE_RETURN, 5, WH, "6", null).appliesTo(sale.entryId())));
    long opening = uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT MIN(id) AS id FROM inventory_entries WHERE product_id = 5", rs -> rs.getLong("id"))).orElseThrow();
    assertEquals(Map.of("movements[0].appliesToEntryId", "NOT_OUTGOING"),
        fieldErrors(in(EntryType.SALE_RETURN, 5, WH, "1", null).appliesTo(opening)));
    assertEquals(Map.of("movements[0].appliesToEntryId", "ANOTHER_PRODUCT"),
        fieldErrors(in(EntryType.SALE_RETURN, 6, WH, "1", "1").appliesTo(sale.entryId())));
    assertEquals(Map.of("movements[0].appliesToEntryId", "NOT_FOUND"),
        fieldErrors(in(EntryType.SALE_RETURN, 5, WH, "1", null).appliesTo(999_999L)));
  }

  // ---- below zero ----

  @Test
  void goingBelowZeroWarnsByDefaultAndTheStockThatFillsItAdjustsTheCost() {
    post(in(EntryType.OPENING, 7, WH, "2", "5"));
    PostingResult sold = post(out(EntryType.SALE, 7, WH, "5"));
    PostedMovement sale = sold.movements().get(0);
    assertAmount("-25.00", sale.cost()); // the 2 on hand and 3 more, at the average
    assertTrue(sale.whileNegative());
    assertEquals(1, sold.warnings().size());
    InventoryApi.StockWarning w = sold.warnings().get(0);
    assertEquals("NEGATIVE_STOCK", w.code());
    assertEquals(0, w.index());
    assertAmount("-3", w.onHand());
    assertTrue(uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT costed_while_negative FROM inventory_entries WHERE id = ?", rs -> rs.getBoolean(1),
        sale.entryId())).orElseThrow());

    PostedMovement filled = postOne(in(EntryType.POSITIVE_ADJ, 7, WH, "5", "6"));
    assertAmount("30.00", filled.cost());
    assertAmount("-3.00", filled.adjustment()); // the 3 sold at 5 cost 6
    Balance b = balance(7, WH);
    assertAmount("2", b.onHand());
    assertAmount("12.00", b.value());
    assertAmount("6", b.averageCost());
    assertEquals(List.of("DIRECT 30.0000", "ADJUSTMENT -3.0000"), uow.executeReadOnly(u -> Jdbc.queryList(u,
        "SELECT kind, cost_amount FROM inventory_value_entries WHERE entry_id = ? ORDER BY id",
        rs -> rs.getString(1) + " " + rs.getBigDecimal(2).toPlainString(), filled.entryId())));
  }

  @Test
  void aLocationThatAllowsItSaysNothingAndOneThatBlocksRefuses() {
    PostingResult r = post(out(EntryType.SALE, WITH_FALLBACK, FLOOR, "1"));
    assertTrue(r.warnings().isEmpty());
    assertAmount("-2.50", r.movements().get(0).cost()); // never had stock: the fallback

    post(in(EntryType.OPENING, 8, DEFECTIVE, "1", "3"), in(EntryType.OPENING, 9, WH, "5", "1"));
    long before = entries(8) + entries(9);
    ConflictException e = assertThrows(ConflictException.class, () -> post(out(EntryType.NEGATIVE_ADJ, 9, WH, "1"),
        out(EntryType.NEGATIVE_ADJ, 8, DEFECTIVE, "2")));
    assertEquals("INSUFFICIENT_STOCK", e.code());
    assertEquals("P-8", e.params().get("product"));
    assertEquals("1", e.params().get("onHand"));
    assertEquals("2", e.params().get("quantity"));
    // nothing of the posting was written, the movement that passed included
    assertEquals(before, entries(8) + entries(9));
    assertAmount("5", balance(9, WH).onHand());
  }

  @Test
  void stockWithNoCostAnywhereCantGoBelowZero() {
    ConflictException e = assertThrows(ConflictException.class, () -> post(out(EntryType.SALE, 10, WH, "1")));
    assertEquals("NO_COST", e.code());
    assertEquals("P-10", e.params().get("product"));
  }

  // ---- what a posting refuses ----

  @Test
  void aPostingIsCheckedWholeBeforeAnythingIsWritten() {
    assertEquals(Map.of("movements[0].quantity", "MUST_BE_NEGATIVE"),
        fieldErrors(in(EntryType.SALE, 11, WH, "1", null)));
    assertEquals(Map.of("movements[0].quantity", "MUST_BE_POSITIVE"),
        fieldErrors(Movement.of(EntryType.OPENING, 11, WH, d("-1"))));
    assertEquals(Map.of("movements[0].quantity", "ZERO"), fieldErrors(Movement.of(EntryType.COUNT, 11, WH, d("0"))));
    assertEquals(Map.of("movements[0].quantity", "TOO_MANY_DECIMALS"),
        fieldErrors(in(EntryType.OPENING, 11, WH, "1.00001", "1")));
    assertEquals(Map.of("movements[0].unitCost", "NOT_INCOMING"),
        fieldErrors(out(EntryType.SALE, 11, WH, "1").unitCost(d("1"))));
    assertEquals(Map.of("movements[0].unitCost", "TOO_MANY_DECIMALS"),
        fieldErrors(in(EntryType.OPENING, 11, WH, "1", "1.0000001")));
    assertEquals(Map.of("movements[0].productId", "NOT_AN_INVENTORY_PRODUCT"),
        fieldErrors(in(EntryType.OPENING, SERVICE, WH, "1", "1")));
    assertEquals(Map.of("movements[0].productId", "NOT_FOUND", "movements[1].locationId", "NOT_FOUND"),
        fieldErrors(in(EntryType.OPENING, OTHER_PRODUCT, WH, "1", "1"),
            in(EntryType.OPENING, 11, OTHER_LOCATION, "1", "1")));
    assertEquals(Map.of("movements[0].locationId", "LOCATION_DISABLED"),
        fieldErrors(in(EntryType.OPENING, 11, DISABLED, "1", "1")));
    assertEquals(Map.of("movements", "REQUIRED"), fieldErrors());
    // the good movement of a bad posting isn't written either
    fieldErrors(in(EntryType.OPENING, 11, WH, "1", "1"), in(EntryType.OPENING, SERVICE, WH, "1", "1"));
    assertEquals(0, entries(11));

    // a count goes either way
    post(in(EntryType.COUNT, 11, WH, "3", "1"));
    post(out(EntryType.COUNT, 11, WH, "1"));
    assertAmount("2", balance(11, WH).onHand());
  }

  // ---- what the ledger keeps ----

  @Test
  void aProductThatMovedKeepsItsTypeAndProductsInventoryNamesStay() throws Exception {
    post(in(EntryType.OPENING, 12, WH, "1", "1"));
    HttpResponse<String> r = stack.send("PATCH", "/masterdata/products/12", "{\"version\":0,\"type\":\"SERVICE\"}",
        admin);
    assertEquals(422, r.statusCode(), r.body());
    assertEquals("LOCKED", MySqlTestStack.json(r).get("errors").get(0).get("code").asText());
    // and its stock unit (§33.17); the price unit is fixed for every product that exists
    r = stack.send("PATCH", "/masterdata/products/12", "{\"version\":0,\"unitOfMeasureId\":%d}".formatted(
        stack.idOf("units_of_measure", 2, "KG")), admin);
    assertEquals(422, r.statusCode(), r.body());
    assertEquals("LOCKED", MySqlTestStack.json(r).get("errors").get(0).get("code").asText());
    var meta = MySqlTestStack.json(stack.send("GET", "/masterdata/products/12", null, admin)).get("_meta");
    List<String> locked = new ArrayList<>();
    meta.get("locked").forEach(f -> locked.add(f.asText()));
    assertEquals(List.of("priceUnitId", "type", "unitOfMeasureId"), locked);
    assertFalse(meta.get("can").get("delete").asBoolean());
    assertEquals(409, stack.send("DELETE", "/masterdata/products/12?version=0", null, admin).statusCode());
    // other fields still change
    assertEquals(200, stack.send("PATCH", "/masterdata/products/12", "{\"version\":0,\"name\":\"Renamed\"}",
        admin).statusCode());

    // a product with only a product site can't be deleted either; one with nothing
    // can, and change type
    uow.run(u -> Jdbc.update(u,
        """
            INSERT INTO product_sites (company_id, product_id, site_id, created_by, updated_by, version, replenishment, created_at, updated_at,
                                       is_enabled, live_key)
            VALUES (2, 13, 1, 2, 2, 0, 'PURCHASE', UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE, 1)"""));
    assertEquals(409, stack.send("DELETE", "/masterdata/products/13?version=0", null, admin).statusCode());
    assertEquals(200, stack.send("PATCH", "/masterdata/products/13", "{\"version\":0,\"type\":\"NON_INVENTORY\"}",
        admin).statusCode());
    assertEquals(204, stack.send("DELETE", "/masterdata/products/14?version=0", null, admin).statusCode());
  }

  @Test
  void aLocationWhereStockMovedCantBeDeleted() throws Exception {
    long id = uow.execute(u -> Jdbc.insert(u,
        """
            INSERT INTO locations (company_id, site_id, code, name, purpose, is_sellable, created_by, updated_by, version, is_enabled, created_at, updated_at,
                                   live_key)
            VALUES (2, 1, 'WH-TMP', 'Temporary', 'STOCK', TRUE, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP(), 1)"""));
    post(in(EntryType.OPENING, 15, id, "1", "1"), out(EntryType.NEGATIVE_ADJ, 15, id, "1"));
    assertAmount("0", balance(15, id).onHand());
    assertEquals(409, stack.send("DELETE", "/inventory/locations/" + id + "?version=0", null, admin).statusCode());
  }

  // ---- the ledger against the balances ----

  /**
   * Random postings over a few products and locations: every balance equals
   * the sums of its entries and value entries, and is at zero value at zero
   * quantity.
   */
  @Test
  void theBalancesAreTheSumsOfTheLedger() {
    Random random = new Random(42);
    long[] products = { 20, 21, 22, 23 };
    long[] locations = { WH, FLOOR };
    for (int p : new int[] { 20, 21, 22, 23 }) {
      post(in(EntryType.OPENING, p, WH, "1", "1.25"));
    }
    for (int i = 0; i < 150; i++) {
      List<Movement> ms = new ArrayList<>();
      for (int j = 0; j < 1 + random.nextInt(4); j++) {
        long product = products[random.nextInt(products.length)];
        long location = locations[random.nextInt(locations.length)];
        String q = BigDecimal.valueOf(1 + random.nextInt(5000), random.nextInt(3)).toPlainString();
        if (random.nextBoolean()) {
          ms.add(in(EntryType.POSITIVE_ADJ, product, location, q,
              BigDecimal.valueOf(random.nextInt(1_000_000), 4).toPlainString()));
        } else {
          ms.add(out(location == WH ? EntryType.SALE : EntryType.TRANSFER_OUT, product, location, q));
        }
      }
      try {
        post(ms.toArray(Movement[]::new));
      } catch (ConflictException e) {
        assertEquals("NO_COST", e.code()); // the floor, before it ever had the product
      }
    }
    List<String> mismatches = uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT b.product_id, b.location_id, b.on_hand, b.value, e.quantity, e.cost
        FROM inventory_balances b
        LEFT JOIN (SELECT product_id, location_id, SUM(quantity) AS quantity,
                          SUM((SELECT SUM(cost_amount) FROM inventory_value_entries v WHERE v.entry_id = x.id)) AS cost
                   FROM inventory_entries x GROUP BY product_id, location_id) e
          ON e.product_id = b.product_id AND e.location_id = b.location_id
        WHERE b.on_hand <> COALESCE(e.quantity, 0) OR b.value <> COALESCE(e.cost, 0)
           OR (b.on_hand = 0 AND b.value <> 0)""",
        rs -> rs.getLong(1) + "@" + rs.getLong(2) + ": " + rs.getBigDecimal(3) + " / " + rs.getBigDecimal(4)
            + " vs " + rs.getBigDecimal(5) + " / " + rs.getBigDecimal(6)));
    assertEquals(List.of(), mismatches);
  }

  // ---- at once ----

  /**
   * Two writers posting on the same two products in opposite orders, many
   * times: the balances are locked in (product, location) order, so neither
   * deadlocks, and no movement is lost.
   */
  @Test
  void twoPostingsOnTheSameProductsAtOnceNeitherDeadlockNorLoseAnUpdate() throws Exception {
    post(in(EntryType.OPENING, 30, WH, "1000", "2"), in(EntryType.OPENING, 31, WH, "1000", "3"));
    int rounds = 40;
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Callable<Void> forward = () -> {
        for (int i = 0; i < rounds; i++) {
          post(out(EntryType.SALE, 30, WH, "1"), out(EntryType.SALE, 31, WH, "1"));
        }
        return null;
      };
      Callable<Void> backward = () -> {
        for (int i = 0; i < rounds; i++) {
          post(out(EntryType.SALE, 31, WH, "2"), out(EntryType.SALE, 30, WH, "2"));
        }
        return null;
      };
      List<Future<Void>> done = pool.invokeAll(List.of(forward, backward));
      for (Future<Void> f : done) {
        f.get(); // rethrows a deadlock, if any
      }
    } finally {
      pool.shutdownNow();
    }
    assertAmount(String.valueOf(1000 - 3 * rounds), balance(30, WH).onHand());
    assertAmount(String.valueOf(1000 - 3 * rounds), balance(31, WH).onHand());
    assertAmount(String.valueOf(2 * (1000 - 3 * rounds)), balance(30, WH).value());
    assertAmount(String.valueOf(3 * (1000 - 3 * rounds)), balance(31, WH).value());
  }
}
