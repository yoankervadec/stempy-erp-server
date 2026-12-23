package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.DemandRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.EntryType;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.LineDemand;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Movement;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostingRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostingResult;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.ReservationWarning;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteAvailability;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Want;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobContext;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.TriggerType;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Reservations (docs/ARCHITECTURE.md §30.5, §33.15 step 9a) through
 * InventoryApi and the allocation job, against the real schema: a line is
 * waiting until the job runs; the oldest order is served first and the rest
 * is backordered; free stock only; what came in goes to the oldest waiting;
 * lines wanting less, gone or moved give their stock back at the next run; a
 * reserved posting gives its reservation up at once; a cash sale taking
 * reserved stock warns, and the job cuts the newest orders; the job skips a
 * document being saved instead of waiting for it; the refusals; documents,
 * sales and job runs at once; the lists. After each test every balance's
 * reserved is the sum of its reservations.
 *
 * Locations of ACME: 1 WH-STOCK, 2 MTL-FLOOR, 3 OLD (disabled); 4 is OTHER's.
 * Products: P-1 to P-20, one per test; 90 a service; 91 OTHER's.
 */
class InventoryReservationsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final long ACME = 2;
  private static final long OTHER = 3;
  private static final long U1 = 2;
  private static final long U2 = 3;
  private static final long WH = 1, FLOOR = 2, DISABLED = 3, OTHER_LOCATION = 4;
  private static final long WH_SITE = 1;
  private static final long SERVICE = 90, OTHER_PRODUCT = 91;
  private static final LocalDate DATE = LocalDate.of(2026, 12, 23);
  private static final Instant T0 = Instant.parse("2026-12-01T10:00:00Z");
  private static final String ORDER = "test.order";

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static InventoryApi inventory;
  private static String admin;
  private static final RequestContext RC = new RequestContext("test", U1, ACME, Set.of());

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(InventoryReservationsMySqlTest.class, AuthSettings.defaults(),
        InventoryReservationsMySqlTest::seed);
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
              (3, 2, 2, 'OLD', 'Old shelf', 'STOCK', TRUE, NULL, FALSE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (4, 3, 3, 'O-STOCK', 'Their stock', 'STOCK', TRUE, NULL, TRUE, 3, 3, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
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
    long acmeUnit = seed.idOf("units_of_measure", ACME, "UN");
    long otherUnit = seed.idOf("units_of_measure", OTHER, "UN");
    String acme = acmeUnit + ", " + acmeUnit + ", " + acmeUnit + ", 1, " + seed.idOf("currencies", ACME, "CAD");
    String other = otherUnit + ", " + otherUnit + ", " + otherUnit + ", 1, " + seed.idOf("currencies", OTHER, "CAD");
    for (int i = 1; i <= 20; i++) {
      products.append("(").append(i).append(", 2, 'P-").append(i).append("', 'Product ").append(i)
          .append("', 'INVENTORY', 2, ").append(acme).append(", 1, 2, 2").append(rest).append(", ");
    }
    products.append("(90, 2, 'SVC', 'Installation', 'SERVICE', NULL, ").append(acme).append(", 1, 2, 2").append(rest)
        .append(", ")
        .append("(91, 3, 'O-1', 'Their product', 'INVENTORY', NULL, ").append(other).append(", 2, 3, 3").append(rest);
    seed.st().execute(products.toString());
  }

  // ---- helpers ----

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  private static void assertQty(String expected, BigDecimal actual) {
    assertEquals(0, d(expected).compareTo(actual), () -> "expected " + expected + ", got " + actual);
  }

  private static void stock(long product, long location, String quantity) {
    uow.execute(u -> inventory.post(u, RC, PostingRequest.of(DATE, "test", null, "T-1")
        .movement(Movement.of(EntryType.POSITIVE_ADJ, product, location, d(quantity)))));
  }

  /** A sale; {@code order} and {@code line}: the demand line it posts, else none. */
  private static PostingResult sell(long product, long location, String quantity, Long order, Long line) {
    Movement m = Movement.of(EntryType.SALE, product, location, d(quantity).negate());
    Movement posted = order == null ? m : m.reservedFor(ORDER, order, line);
    return uow.execute(u -> inventory.post(u, RC, PostingRequest.of(DATE, "test", null, "T-2").movement(posted)));
  }

  /** Order {@code id}, ordered {@code minutes} after T0, wants these lines. */
  private static void want(long id, int minutes, Want... lines) {
    uow.execute(u -> {
      inventory.demand(u, RC, request(id, minutes, lines));
      return null;
    });
  }

  private static DemandRequest request(long id, int minutes, Want... lines) {
    DemandRequest r = DemandRequest.of(ORDER, id, "SO-" + id, T0.plusSeconds(60L * minutes));
    for (Want l : lines) {
      r = r.line(l);
    }
    return r;
  }

  private static Want line(long lineId, long product, long location, String quantity) {
    return Want.of(lineId, product, location, d(quantity));
  }

  /** "line status reserved/quantity" per line of the order. */
  private static List<String> lines(long id) {
    return uow.executeReadOnly(u -> inventory.demandLines(u, ACME, ORDER, id)).stream()
        .map(l -> l.lineId() + " " + l.status() + " " + l.reserved().toPlainString() + "/"
            + l.quantity().toPlainString())
        .toList();
  }

  private static BigDecimal reservedAt(long product, long location) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT reserved FROM inventory_balances WHERE product_id = ? AND location_id = ?",
        rs -> rs.getBigDecimal(1), product, location).orElse(BigDecimal.ZERO));
  }

  /** What the order's line holds, wherever. */
  private static BigDecimal holds(long id, long lineId) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, """
        SELECT COALESCE(SUM(quantity), 0) FROM inventory_reservations
        WHERE demand_type = ? AND demand_id = ? AND demand_line_id = ?""",
        rs -> rs.getBigDecimal(1), ORDER, id, lineId).orElseThrow());
  }

  private static Map<String, String> fieldErrors(long id, Want... lines) {
    ValidationFailedException e = assertThrows(ValidationFailedException.class, () -> want(id, 0, lines));
    Map<String, String> out = new HashMap<>();
    for (FieldError fe : e.fieldErrors()) {
      out.put(fe.field(), fe.code());
    }
    return out;
  }

  /** Every balance's reserved is the sum of its reservations, between runs too (§30.5). */
  @AfterEach
  void balancesAgreeWithTheReservations() {
    List<String> off = uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT b.product_id, b.location_id FROM inventory_balances b
        LEFT JOIN inventory_reservations r ON r.product_id = b.product_id AND r.location_id = b.location_id
        GROUP BY b.id, b.product_id, b.location_id, b.reserved
        HAVING b.reserved <> COALESCE(SUM(r.quantity), 0)""", rs -> rs.getLong(1) + "@" + rs.getLong(2)));
    assertEquals(List.of(), off);
  }

  // ---- allocating ----

  @Test
  void aLineWaitsForTheJobThenTheOldestOrderIsServedFirst() throws Exception {
    stock(1, WH, "10");
    // saved first, ordered later
    want(101, 20, line(1, 1, WH, "6"));
    want(100, 10, line(1, 1, WH, "6"));
    want(102, 30, line(1, 1, WH, "2"));
    assertEquals(List.of("1 PENDING 0/6"), lines(100));
    assertQty("0", reservedAt(1, WH));

    runJob();
    assertEquals(List.of("1 RESERVED 6/6"), lines(100));
    assertEquals(List.of("1 BACKORDERED 4/6"), lines(101));
    assertEquals(List.of("1 BACKORDERED 0/2"), lines(102));
    LineDemand l = uow.executeReadOnly(u -> inventory.demandLines(u, ACME, ORDER, 101)).get(0);
    assertQty("2", l.backorder());
    assertQty("10", reservedAt(1, WH));
    SiteAvailability site = uow.executeReadOnly(u -> inventory.availability(u, RC,
        InventoryApi.AvailabilityRequest.at(WH_SITE).product(1, BigDecimal.ONE))).rows().get(0);
    assertQty("10", site.reserved());
    assertQty("0", site.available());
  }

  @Test
  void freeStockOnlyAndWhatComesInGoesToTheOldestWaiting() throws Exception {
    stock(2, WH, "5");
    want(110, 10, line(1, 2, WH, "2"));
    want(111, 20, line(1, 2, WH, "3"));
    runJob();
    // the older order now wants more: it doesn't take the newer one's
    want(110, 10, line(1, 2, WH, "6"));
    assertEquals(List.of("1 PENDING 2/6"), lines(110));
    runJob();
    assertEquals(List.of("1 BACKORDERED 2/6"), lines(110));
    assertEquals(List.of("1 RESERVED 3/3"), lines(111));
    want(112, 30, line(1, 2, WH, "1"));
    stock(2, WH, "5");
    runJob();
    assertEquals(List.of("1 RESERVED 6/6"), lines(110));
    assertEquals(List.of("1 RESERVED 1/1"), lines(112));
  }

  @Test
  void linesWantingLessGoneOrMovedGiveTheirStockBackAtTheNextRun() throws Exception {
    stock(4, WH, "10");
    stock(4, FLOOR, "10");
    want(130, 10, line(1, 4, WH, "6"), line(2, 4, WH, "3"));
    runJob();
    assertQty("9", reservedAt(4, WH));
    // line 1 cut to 2, line 2 left out: held until the job's run
    want(130, 10, line(1, 4, WH, "2"));
    assertQty("9", reservedAt(4, WH));
    runJob();
    assertQty("2", reservedAt(4, WH));
    assertEquals(List.of("1 RESERVED 2/2"), lines(130));
    assertQty("0", holds(130, 2));
    // moved to the floor
    want(130, 10, line(1, 4, FLOOR, "4"));
    runJob();
    assertQty("0", reservedAt(4, WH));
    assertQty("4", reservedAt(4, FLOOR));
    // the whole document
    uow.execute(u -> {
      inventory.release(u, RC, ORDER, 130);
      return null;
    });
    assertEquals(List.of(), lines(130));
    runJob();
    assertQty("0", reservedAt(4, FLOOR));
    assertQty("0", holds(130, 1));
  }

  @Test
  void savingAgainUnchangedKeepsTheStatus() throws Exception {
    stock(5, WH, "5");
    want(140, 10, line(1, 5, WH, "3"));
    runJob();
    want(140, 10, line(1, 5, WH, "3"));
    assertEquals(List.of("1 RESERVED 3/3"), lines(140));
    // a line removed and added back in one transaction
    uow.execute(u -> {
      inventory.demand(u, RC, request(140, 10));
      inventory.demand(u, RC, request(140, 10, line(1, 5, WH, "3")));
      return null;
    });
    assertEquals(List.of("1 PENDING 3/3"), lines(140));
  }

  // ---- posting ----

  @Test
  void aReservedPostingGivesItsReservationUpAtOnce() throws Exception {
    stock(7, WH, "10");
    want(160, 10, line(1, 7, WH, "4"));
    want(161, 20, line(1, 7, WH, "6"));
    runJob();
    PostingResult r = sell(7, WH, "3", 161L, 1L);
    assertEquals(List.of(), r.reservationWarnings());
    assertQty("3", holds(161, 1));
    assertQty("7", reservedAt(7, WH));
    // more than it holds: the rest is free stock, if any; here none, so it takes 160's and warns
    PostingResult more = sell(7, WH, "4", 161L, 1L);
    assertQty("0", holds(161, 1));
    assertEquals(1, more.reservationWarnings().size());
    assertQty("1", more.reservationWarnings().get(0).quantity());
    // the order says what it still wants; the job cuts what isn't there
    want(161, 20);
    runJob();
    assertEquals(List.of("1 BACKORDERED 3/4"), lines(160));
  }

  @Test
  void aCashSaleTakesReservedStockWithAWarningAndTheNewestOrderLosesIt() throws Exception {
    stock(3, WH, "6");
    want(120, 10, line(1, 3, WH, "3"));
    want(121, 20, line(1, 3, WH, "3"));
    runJob();
    PostingResult first = sell(3, WH, "2", null, null);
    assertEquals(1, first.reservationWarnings().size());
    ReservationWarning w = first.reservationWarnings().get(0);
    assertEquals("RESERVED_STOCK_TAKEN", w.code());
    assertEquals(0, w.index());
    assertQty("2", w.quantity());
    runJob();
    assertEquals(List.of("1 RESERVED 3/3"), lines(120));
    assertEquals(List.of("1 BACKORDERED 1/3"), lines(121));
  }

  @Test
  void anIncomingMovementCantNameAReservation() {
    ValidationFailedException e = assertThrows(ValidationFailedException.class, () -> uow.execute(u ->
        inventory.post(u, RC, PostingRequest.of(DATE, "test", null, "T-3")
            .movement(Movement.of(EntryType.POSITIVE_ADJ, 14, WH, d("1")).reservedFor(ORDER, 1, 1)))));
    assertEquals("NOT_OUTGOING", e.fieldErrors().get(0).code());
    assertEquals("movements[0].reservedFor", e.fieldErrors().get(0).field());
  }

  // ---- the job and the documents ----

  @Test
  void theJobSkipsADocumentBeingSavedInsteadOfWaiting() throws Exception {
    stock(8, WH, "5");
    want(170, 10, line(1, 8, WH, "2"));
    want(171, 20, line(1, 8, WH, "2"));
    runJob();
    UnitOfWork open = uow.begin();
    try {
      inventory.demand(open, RC, request(170, 10, line(1, 8, WH, "5")));
      long started = System.nanoTime();
      runJob(); // 170 is locked by the open save: left as it is
      assertTrue(System.nanoTime() - started < 20_000_000_000L, "the job waited for the document");
      open.commit();
    } finally {
      open.close();
    }
    assertEquals(List.of("1 PENDING 2/5"), lines(170));
    runJob();
    assertEquals(List.of("1 BACKORDERED 3/5"), lines(170));
    assertEquals(List.of("1 RESERVED 2/2"), lines(171));
  }

  // ---- refusals ----

  @Test
  void aBadRequestIsRefusedAndWantsNothing() {
    stock(9, WH, "5");
    Map<String, String> errors = fieldErrors(180, line(1, 9, WH, "-1"), line(1, 9, WH, "1"),
        line(2, 9, WH, "1.00001"));
    assertEquals("TOO_SMALL", errors.get("lines[0].quantity"));
    assertEquals("DUPLICATE_LINE", errors.get("lines[1].lineId"));
    assertTrue(errors.containsKey("lines[2].quantity"));

    errors = fieldErrors(180, line(1, SERVICE, WH, "1"), line(2, OTHER_PRODUCT, WH, "1"),
        line(3, 9, OTHER_LOCATION, "1"), line(4, 9, DISABLED, "1"));
    assertEquals(Map.of("lines[0].productId", "NOT_AN_INVENTORY_PRODUCT", "lines[1].productId", "NOT_FOUND",
        "lines[2].locationId", "NOT_FOUND", "lines[3].locationId", "LOCATION_DISABLED"), errors);
    assertEquals(List.of(), lines(180));
  }

  // ---- at once ----

  @Test
  void documentsSalesAndTheJobAtOnce() throws Exception {
    stock(10, WH, "20");
    stock(11, WH, "20");
    ExecutorService pool = Executors.newFixedThreadPool(10);
    try {
      List<Callable<Object>> tasks = new ArrayList<>();
      for (int i = 0; i < 8; i++) {
        long id = 200 + i;
        int minutes = i;
        boolean flip = i % 2 == 1;
        tasks.add(() -> {
          want(id, minutes, flip ? line(1, 11, WH, "3") : line(1, 10, WH, "3"), line(2, flip ? 10 : 11, WH, "2"));
          return null;
        });
      }
      for (int i = 0; i < 4; i++) {
        long product = 10 + i % 2;
        tasks.add(() -> sell(product, WH, "2", null, null));
      }
      for (int i = 0; i < 3; i++) {
        tasks.add(() -> {
          runJob();
          return null;
        });
      }
      for (Future<Object> f : pool.invokeAll(tasks)) {
        f.get();
      }
    } finally {
      pool.shutdownNow();
    }
    runJob();
    // 16 left of each, 20 wanted of each: all held, and the oldest orders hold all they want
    assertQty("16", reservedAt(10, WH));
    assertQty("16", reservedAt(11, WH));
    assertEquals(List.of("1 RESERVED 3/3", "2 RESERVED 2/2"), lines(200));
    for (long id = 200; id < 208; id++) {
      for (String l : lines(id)) {
        assertTrue(!l.contains("PENDING"), id + ": " + l);
      }
    }
  }

  // ---- the lists ----

  @Test
  void demandAndReservationsAreListedReadOnly() throws Exception {
    stock(12, WH, "5");
    want(190, 10, line(1, 12, WH, "2"));
    runJob();
    HttpResponse<String> r = stack.send("QUERY", "/inventory/demands",
        "{\"where\": {\"field\": \"demandNo\", \"op\": \"equals\", \"value\": \"SO-190\"}}", admin);
    assertEquals(200, r.statusCode(), r.body());
    JsonNode data = MySqlTestStack.json(r).get("data");
    assertEquals(1, data.size(), r.body());
    assertEquals("RESERVED", data.get(0).get("status").asText());
    r = stack.send("QUERY", "/inventory/reservations",
        "{\"where\": {\"field\": \"demandId\", \"op\": \"equals\", \"value\": 190}}", admin);
    assertEquals(200, r.statusCode(), r.body());
    data = MySqlTestStack.json(r).get("data");
    assertEquals(1, data.size(), r.body());
    assertEquals("ON_HAND", data.get(0).get("supplyType").asText());
    assertEquals(WH, data.get(0).get("supplyId").asLong());
    assertQty("2", d(data.get(0).get("quantity").asText()));
    for (String path : List.of("/inventory/demands", "/inventory/reservations")) {
      int post = stack.send("POST", path, "{}", admin).statusCode();
      assertTrue(post == 404 || post == 405, path + " POST answered " + post);
    }
  }

  private static void runJob() throws Exception {
    Scheduler scheduler = stack.services().get(Scheduler.class);
    scheduler.jobType(ReservationService.ALLOCATE_JOB).orElseThrow().job().execute(new JobContext() {
      @Override
      public long runId() {
        return 0;
      }

      @Override
      public long scheduleId() {
        return 0;
      }

      @Override
      public String scheduleName() {
        return "test";
      }

      @Override
      public String jobKey() {
        return ReservationService.ALLOCATE_JOB;
      }

      @Override
      public TriggerType trigger() {
        return TriggerType.MANUAL;
      }

      @Override
      public int attempt() {
        return 1;
      }

      @Override
      public Instant scheduledFor() {
        return Instant.now();
      }

      @Override
      public OptionalLong companyId() {
        return OptionalLong.empty();
      }

      @Override
      public OptionalLong requestedBy() {
        return OptionalLong.empty();
      }

      @Override
      public RequestContext requestContext() {
        return new RequestContext("job-test", 1, 0, Set.of());
      }

      @Override
      public JsonNode parameters() {
        return JsonNodeFactory.instance.objectNode();
      }

      @Override
      public boolean isCancelled() {
        return false;
      }

      @Override
      public void throwIfCancelled() {
      }

      @Override
      public void setResultSummary(String summary) {
      }
    });
  }
}
