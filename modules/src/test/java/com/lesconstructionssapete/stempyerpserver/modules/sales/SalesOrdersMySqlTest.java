package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationService;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobContext;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.TriggerType;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Back-office sales orders (docs/ARCHITECTURE.md §33.8, §33.15 step 9b1)
 * against MySQL: numbered SO-000001 when first saved (not by a calculation,
 * not by a refused save), dated today, from the setup's default location,
 * priced as an invoice; every inventory line reserved at the order's
 * location by the allocation job, PENDING until its run, short of stock a
 * backorder, the oldest order first; a changed line waits again, a removed
 * line and a deleted order give their stock back; services and text lines
 * reserve nothing; what a save refuses.
 *
 * Locations of ACME's warehouse (site 10): 1 WH-STOCK (sellable, the setup's
 * default), 2 WH-OTHER (sellable), 3 WH-OFF (disabled).
 */
class SalesOrdersMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String ORDERS = SalesModule.ORDERS_PATH;
  private static final String POSTED_ORDERS = SalesModule.POSTED_ORDERS_PATH;
  private static final long STOCK = 1, OTHER = 2, DISABLED = 3;

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin;
  private static long cad, unit, category, quebec;
  private static int products;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SalesOrdersMySqlTest.class, AuthSettings.defaults(), SalesOrdersMySqlTest::seed);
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
    ok(201, send("POST", "/pricing/reason-codes",
        "{\"code\": \"LOYAL\", \"name\": \"Loyal customer\", \"kind\": \"DISCOUNT\"}"));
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
          (2, 2, 10, 'WH-OTHER', 'Other', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (3, 2, 10, 'WH-OFF', 'Closed', 'STOCK', TRUE, NULL, 2, 2, 0, FALSE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- the order ----

  @Test
  void aNewOrderIsNumberedDatedPricedAndWaitsForTheJob() throws Exception {
    long p = product("INVENTORY");
    opening(p, STOCK, "20");
    // a calculation takes no number, nor does a refused save
    JsonNode calculated = ok(200, send("POST", ORDERS + "/calculate", order(line(p, "3"))));
    assertTrue(calculated.path("orderNo").isMissingNode() || calculated.get("orderNo").isNull(),
        calculated.toString());
    assertEquals(List.of("lines:NO_LINES"), errors(send("POST", ORDERS, order())));
    String before = lastNumber();

    JsonNode o = ok(201, send("POST", ORDERS, order(line(p, "3"))));
    assertEquals(next(before), o.get("orderNo").asText());
    assertEquals("OPEN", o.get("status").asText());
    assertEquals(STOCK, o.get("locationId").asLong());
    assertTrue(o.get("orderDate").asText().matches("\\d{4}-\\d{2}-\\d{2}"), o.toString());
    assertTrue(o.get("dueDate") == null, "no due date on an order: " + o);
    JsonNode line = o.get("lines").get(0);
    assertEquals(0, new BigDecimal("100").compareTo(decimal(line.get("unitPrice"))), line.toString());
    assertEquals(0, new BigDecimal("300").compareTo(decimal(o.get("subtotal"))), o.toString());
    assertEquals("CA-QC", o.get("placeOfSupply").asText());

    assertEquals(List.of("PENDING 0/3"), reservations(id(o)));
    runJob();
    assertEquals(List.of("RESERVED 3/3"), reservations(id(o)));
    assertEquals(0, new BigDecimal("3").compareTo(reserved(p, STOCK)));
  }

  @Test
  void shortOfStockTheRestIsABackorderAndTheOldestOrderGoesFirst() throws Exception {
    long p = product("INVENTORY");
    opening(p, STOCK, "10");
    long first = id(ok(201, send("POST", ORDERS, order(line(p, "6")))));
    long second = id(ok(201, send("POST", ORDERS, order(line(p, "6")))));
    runJob();
    assertEquals(List.of("RESERVED 6/6"), reservations(first));
    assertEquals(List.of("BACKORDERED 4/6"), reservations(second));
    JsonNode lines = ok(200, send("GET", ORDERS + "/" + second + "/reservations", null)).get("lines");
    assertEquals(0, new BigDecimal("2").compareTo(decimal(lines.get(0).get("backorder"))), lines.toString());

    // deleting the first gives its stock to the second at the next run
    JsonNode o = ok(200, send("GET", ORDERS + "/" + first, null));
    ok(204, send("DELETE", ORDERS + "/" + first + "?version=" + o.get("version").asLong(), null));
    assertEquals(0, demands(first));
    runJob();
    assertEquals(List.of("RESERVED 6/6"), reservations(second));
    assertEquals(0, new BigDecimal("6").compareTo(reserved(p, STOCK)));
  }

  @Test
  void aChangedLineWaitsAgainAndARemovedLineGivesItsStockBack() throws Exception {
    long p = product("INVENTORY");
    long q = product("INVENTORY");
    opening(p, STOCK, "10");
    opening(q, STOCK, "10");
    JsonNode o = ok(201, send("POST", ORDERS, order(line(p, "2"), line(q, "3"))));
    runJob();
    assertEquals(List.of("RESERVED 2/2", "RESERVED 3/3"), reservations(id(o)));

    long pLine = id(o.get("lines").get(0));
    JsonNode changed = ok(200, send("PATCH", ORDERS + "/" + id(o), """
        {"version": %d, "lines": [{"id": %d, "quantity": "5"}]}""".formatted(o.get("version").asLong(), pLine)));
    assertEquals(1, changed.get("lines").size());
    assertEquals(List.of("PENDING 2/5"), reservations(id(o)));
    runJob();
    assertEquals(List.of("RESERVED 5/5"), reservations(id(o)));
    assertEquals(0, reserved(q, STOCK).signum(), "the removed line's stock is free again");

    // a new location: every line waits there, and the old one's stock is free at the next run
    ok(200, send("PATCH", ORDERS + "/" + id(o), "{\"version\": %d, \"locationId\": %d}"
        .formatted(changed.get("version").asLong(), OTHER)));
    runJob();
    assertEquals(List.of("BACKORDERED 0/5"), reservations(id(o)));
    assertEquals(0, reserved(p, STOCK).signum());
  }

  @Test
  void servicesAndTextLinesReserveNothing() throws Exception {
    long p = product("INVENTORY");
    long service = product("SERVICE");
    opening(p, STOCK, "10");
    JsonNode o = ok(201, send("POST", ORDERS, order(line(p, "1"), line(service, "2"),
        "{\"description\": \"Delivery\", \"quantity\": \"1\", \"unitPrice\": \"50\"}")));
    assertEquals(3, o.get("lines").size());
    assertEquals(1, demands(id(o)));
    runJob();
    assertEquals(List.of("RESERVED 1/1"), reservations(id(o)));
  }

  @Test
  void whatASaveRefuses() throws Exception {
    long p = product("INVENTORY");
    assertEquals(List.of("locationId:LOCATION_DISABLED"),
        errors(send("POST", ORDERS, order(",\"locationId\": " + DISABLED, line(p, "1")))));
    assertEquals(List.of("orderNo:READ_ONLY"),
        errors(send("POST", ORDERS, order(",\"orderNo\": \"MINE\"", line(p, "1")))));
    JsonNode missing = ok(404, send("GET", ORDERS + "/999999/reservations", null));
    assertEquals("NOT_FOUND", missing.get("code").asText());
  }

  // ---- posting (9b2) ----

  @Test
  void postingAllLinesMakesAnInvoiceAndTakesTheReservedStock() throws Exception {
    long p = product("INVENTORY");
    long service = product("SERVICE");
    opening(p, STOCK, "10");
    JsonNode o = ok(201, send("POST", ORDERS, order(line(p, "4"), line(service, "1"),
        "{\"description\": \"Delivery\", \"quantity\": \"1\", \"unitPrice\": \"50\"}")));
    runJob();
    assertEquals(List.of("RESERVED 4/4"), reservations(id(o)));

    JsonNode posted = ok(200, send("POST", ORDERS + "/" + id(o) + "/post", null));
    long invoiceId = posted.get("invoiceId").asLong();
    assertTrue(posted.get("invoiceNo").asText().startsWith("INV-"), posted.toString());
    assertEquals(0, decimal(o.get("total")).compareTo(decimal(posted.get("total"))), posted.toString());
    posted.get("order").get("lines").forEach(l -> assertEquals(invoiceId, l.get("postedInvoiceId").asLong()));

    // the invoice: posted, three lines, the order's amounts; the stock gone with its reservation
    assertEquals(3, count("SELECT COUNT(*) FROM posted_sales_invoice_lines WHERE invoice_id = ?", invoiceId));
    assertEquals(0, decimal(o.get("subtotal")).compareTo(value(
        "SELECT subtotal FROM posted_sales_invoices WHERE id = ?", invoiceId)));
    assertEquals(0, new BigDecimal("6").compareTo(onHand(p, STOCK)));
    assertEquals(0, reserved(p, STOCK).signum());
    assertEquals(0, demands(id(o)));
    assertEquals(0, count("SELECT COUNT(*) FROM inventory_reservations WHERE demand_type = 'sales.order'"
        + " AND demand_id = ?", id(o)));
    // the register entry is the order's
    assertEquals(1, count("SELECT COUNT(*) FROM sales_register_entries WHERE source_type = 'SALES_ORDER'"
        + " AND source_id = ? AND source_no = ?", id(o), o.get("orderNo").asText()));

    // its last lines: the order is done, moved to the posted orders with its lines and their ids
    assertTrue(posted.get("done").asBoolean(), posted.toString());
    assertEquals("POSTED", posted.get("order").get("status").asText());
    JsonNode done = ok(200, send("GET", POSTED_ORDERS + "/" + id(o), null));
    assertEquals(o.get("orderNo").asText(), done.get("orderNo").asText());
    assertEquals(3, done.get("lines").size());
    assertEquals(id(o.get("lines").get(0)), id(done.get("lines").get(0)));
    assertTrue(done.get("completedAt").isTextual(), done.toString());
    assertEquals(0, count("SELECT COUNT(*) FROM sales_orders WHERE id = ?", id(o)));
    assertEquals(0, count("SELECT COUNT(*) FROM sales_order_lines WHERE order_id = ?", id(o)));
    refused(404, "NOT_FOUND", send("GET", ORDERS + "/" + id(o), null));
    refused(404, "NOT_FOUND", send("POST", ORDERS + "/" + id(o) + "/post", null));
  }

  @Test
  void someLinesPostNowTheRestLaterEachWhole() throws Exception {
    long p = product("INVENTORY");
    long q = product("INVENTORY");
    opening(p, STOCK, "10");
    opening(q, STOCK, "10");
    // the order's discount, an amount, spread over both lines: each invoice takes its lines' shares
    JsonNode o = ok(201, send("POST", ORDERS, order(",\"discountAmount\": \"30\", \"discountReasonCode\": \"LOYAL\"",
        line(p, "1"), line(q, "2"))));
    runJob();
    long first = id(o.get("lines").get(0));
    long second = id(o.get("lines").get(1));
    BigDecimal firstShare = decimal(o.get("lines").get(0).get("orderDiscountAmount"));

    refused(409, "VERSION_CONFLICT", send("POST", ORDERS + "/" + id(o) + "/post",
        "{\"version\": %d, \"lineIds\": [%d]}".formatted(o.get("version").asLong() + 7, first)));
    assertEquals(List.of("lineIds[1]:NOT_A_LINE_OF_THE_ORDER"), errors(send("POST", ORDERS + "/" + id(o) + "/post",
        "{\"lineIds\": [%d, 999999]}".formatted(first))));

    JsonNode one = ok(200, send("POST", ORDERS + "/" + id(o) + "/post", "{\"version\": %d, \"lineIds\": [%d]}"
        .formatted(o.get("version").asLong(), first)));
    long invoice = one.get("invoiceId").asLong();
    assertEquals(0, firstShare.compareTo(value(
        "SELECT order_discount_total FROM posted_sales_invoices WHERE id = ?", invoice)));
    assertEquals(0, decimal(o.get("lines").get(0).get("lineAmount")).compareTo(value(
        "SELECT subtotal FROM posted_sales_invoices WHERE id = ?", invoice)));
    assertEquals(0, new BigDecimal("9").compareTo(onHand(p, STOCK)));
    // the second line still holds its stock, and waits for its own posting
    assertEquals(List.of("RESERVED 2/2"), reservations(id(o)));
    assertEquals(0, new BigDecimal("2").compareTo(reserved(q, STOCK)));
    assertEquals(List.of("lineIds[0]:LINE_ALREADY_POSTED"), errors(send("POST", ORDERS + "/" + id(o) + "/post",
        "{\"lineIds\": [%d]}".formatted(first))));
    // a line posted: the order no longer changes
    assertTrue(!one.get("done").asBoolean(), one.toString());
    long version = one.get("order").get("version").asLong();
    refused(409, "RECORD_LOCKED", send("PATCH", ORDERS + "/" + id(o),
        "{\"version\": %d, \"notes\": \"late\"}".formatted(version)));
    refused(409, "RECORD_LOCKED", send("DELETE", ORDERS + "/" + id(o) + "?version=" + version, null));

    JsonNode two = ok(200, send("POST", ORDERS + "/" + id(o) + "/post", "{\"postingDate\": \"2026-11-20\"}"));
    assertEquals(List.of(second), List.of(two.get("lineIds").get(0).asLong()));
    assertEquals("2026-11-20", text("SELECT invoice_date FROM posted_sales_invoices WHERE id = ?",
        two.get("invoiceId").asLong()));
    assertEquals(0, new BigDecimal("8").compareTo(onHand(q, STOCK)));
    assertEquals(0, reserved(q, STOCK).signum());
    // both invoices together are the order before tax; each invoice rounds its own taxes, so its total may be
    // a cent off the order's (here 310.44 against 310.43)
    BigDecimal invoiced = value("SELECT SUM(subtotal) FROM posted_sales_invoices WHERE id IN (?, ?)", invoice,
        two.get("invoiceId").asLong());
    assertEquals(0, decimal(o.get("subtotal")).compareTo(invoiced), o.toString());
    assertEquals(0, new BigDecimal("310.44").compareTo(value(
        "SELECT SUM(total) FROM posted_sales_invoices WHERE id IN (?, ?)", invoice, two.get("invoiceId").asLong())));
    assertEquals(2, count("SELECT COUNT(*) FROM sales_register_entries WHERE source_type = 'SALES_ORDER'"
        + " AND source_id = ?", id(o)));
  }

  // ---- closing (9b3) ----

  @Test
  void closingWhatIsLeftReleasesItsStockAndKeepsTheOrder() throws Exception {
    long p = product("INVENTORY");
    long q = product("INVENTORY");
    opening(p, STOCK, "10");
    opening(q, STOCK, "10");
    JsonNode o = ok(201, send("POST", ORDERS, order(line(p, "1"), line(q, "4"))));
    runJob();
    long first = id(o.get("lines").get(0));
    JsonNode one = ok(200, send("POST", ORDERS + "/" + id(o) + "/post", "{\"lineIds\": [%d]}".formatted(first)));
    assertEquals(0, new BigDecimal("4").compareTo(reserved(q, STOCK)));

    refused(409, "VERSION_CONFLICT", send("POST", ORDERS + "/" + id(o) + "/close", "{\"version\": 99}"));
    assertEquals(List.of("reason:TOO_LONG"), errors(send("POST", ORDERS + "/" + id(o) + "/close",
        "{\"reason\": \"%s\"}".formatted("x".repeat(256)))));
    JsonNode closed = ok(200, send("POST", ORDERS + "/" + id(o) + "/close",
        "{\"version\": %d, \"reason\": \"Customer cancelled the rest\"}"
            .formatted(one.get("order").get("version").asLong())));
    assertEquals("CLOSED", closed.get("status").asText());
    assertEquals("Customer cancelled the rest", closed.get("closeReason").asText());
    // the posted line keeps its invoice, the other none
    assertEquals(one.get("invoiceId").asLong(), closed.get("lines").get(0).get("postedInvoiceId").asLong());
    assertTrue(closed.get("lines").get(1).get("postedInvoiceId").isNull(), closed.toString());
    // its reservation is released: no demand at once, the stock free at the next run
    assertEquals(0, demands(id(o)));
    runJob();
    assertEquals(0, reserved(q, STOCK).signum());
    assertEquals(0, new BigDecimal("10").compareTo(onHand(q, STOCK)));
    refused(404, "NOT_FOUND", send("POST", ORDERS + "/" + id(o) + "/close", null));
    // its history goes on from the active order's
    JsonNode history = ok(200, send("GET", POSTED_ORDERS + "/" + id(o) + "/history", null));
    assertTrue(history.toString().contains("CLOSED") && history.toString().contains("POSTED"), history.toString());
  }

  @Test
  void anOrderNeverPostedClosesToo() throws Exception {
    long p = product("INVENTORY");
    opening(p, STOCK, "10");
    JsonNode o = ok(201, send("POST", ORDERS, order(line(p, "3"))));
    runJob();
    JsonNode closed = ok(200, send("POST", ORDERS + "/" + id(o) + "/close", null));
    assertEquals("CLOSED", closed.get("status").asText());
    assertTrue(closed.get("closeReason").isNull(), closed.toString());
    assertEquals(1, closed.get("lines").size());
    runJob();
    assertEquals(0, reserved(p, STOCK).signum());
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body) throws Exception {
    return stack.send(method, path, body, admin);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return r.body().isEmpty() ? null : MySqlTestStack.json(r);
  }

  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(p -> out.add(p.get("field").asText() + ":" + p.get("code").asText()));
    return out.stream().sorted().toList();
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  /** A new product priced 100; {@code type} INVENTORY or SERVICE. */
  private static long product(String type) throws Exception {
    products++;
    return id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "SO-P-%d", "name": "Product %d", "type": "%s", "unitAmount": "100", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d}""".formatted(products, products, type, cad, unit,
        category))));
  }

  /** Stock brought in by a posted inventory journal (opening balance) at 40. */
  private static void opening(long product, long location, String quantity) throws Exception {
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "2026-11-15", "description": "Opening", "lines": [{"lineType": "OPENING", "productId": %d,
         "locationId": %d, "quantity": "%s", "unitCost": "40"}]}""".formatted(product, location, quantity))));
    ok(200, send("POST", "/inventory/journals/" + journal + "/post", null));
  }

  private static String line(long product, String quantity) {
    return "{\"productId\": %d, \"quantity\": \"%s\"}".formatted(product, quantity);
  }

  /** A new order to the Quebec client; a first argument starting with a comma adds header fields. */
  private static String order(String... parts) {
    String more = parts.length > 0 && parts[0].startsWith(",") ? parts[0] : "";
    List<String> lines = new ArrayList<>(List.of(parts));
    if (!more.isEmpty()) {
      lines.remove(0);
    }
    return "{\"customerId\": %d%s, \"lines\": [%s]}".formatted(quebec, more, String.join(", ", lines));
  }

  /** "status reserved/quantity" per inventory line, in line order, from GET .../reservations. */
  private static List<String> reservations(long orderId) throws Exception {
    JsonNode lines = ok(200, send("GET", ORDERS + "/" + orderId + "/reservations", null)).get("lines");
    List<String> out = new ArrayList<>();
    lines.forEach(l -> out.add(l.get("status").asText() + " " + plain(l.get("reserved")) + "/"
        + plain(l.get("quantity"))));
    return out;
  }

  private static String plain(JsonNode n) {
    return decimal(n).stripTrailingZeros().toPlainString();
  }

  private static BigDecimal decimal(JsonNode n) {
    return new BigDecimal(n.asText());
  }

  private static void refused(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
  }

  private static int count(String sql, Object... params) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, sql, rs -> rs.getInt(1), params)).orElse(0);
  }

  private static BigDecimal value(String sql, Object... params) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, sql, rs -> rs.getBigDecimal(1), params)).orElseThrow();
  }

  private static String text(String sql, Object... params) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, sql, rs -> rs.getString(1), params)).orElseThrow();
  }

  private static BigDecimal onHand(long product, long location) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT on_hand FROM inventory_balances WHERE product_id = ? AND location_id = ?",
        rs -> rs.getBigDecimal(1), product, location)).orElse(BigDecimal.ZERO);
  }

  private static int demands(long orderId) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT COUNT(*) FROM inventory_demands WHERE demand_type = 'sales.order' AND demand_id = ?",
        rs -> rs.getInt(1), orderId)).orElse(0);
  }

  private static BigDecimal reserved(long product, long location) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT reserved FROM inventory_balances WHERE product_id = ? AND location_id = ?",
        rs -> rs.getBigDecimal(1), product, location)).orElse(BigDecimal.ZERO);
  }

  /** The last order number taken, or null. */
  private static String lastNumber() {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT MAX(order_no) FROM sales_orders WHERE company_id = ?", rs -> rs.getString(1), ACME)).orElse(null);
  }

  private static String next(String last) {
    int n = last == null ? 1 : Integer.parseInt(last.substring(3)) + 1;
    return "SO-%06d".formatted(n);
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
