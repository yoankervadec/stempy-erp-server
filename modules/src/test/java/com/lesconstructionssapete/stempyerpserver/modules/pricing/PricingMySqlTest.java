package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Price;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobContext;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.TriggerType;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Dated prices and price changes (docs/ARCHITECTURE.md §32.2 to §32.4, §32.9
 * steps 1 and 2) over HTTP, against the real schema: a new product's first
 * price, the price no longer patched, drafts with their computed columns and
 * warnings, approval (numbered, applied at once when dated today, refused in
 * the past or against another approved change of the same date), cancelling,
 * the job applying what came due, prices by date for PricingApi and sales
 * invoices, permissions, another company.
 *
 * ACME (America/Toronto, CAD): category HW, products created per test. U1
 * administrates ACME and OTHER; U2 prepares ACME's price changes but may not
 * approve them.
 */
class PricingMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String CHANGES = "/pricing/price-changes";
  private static final long CAD = 1;

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin;
  private static String clerk;
  private static long category;
  private static LocalDate today;
  private static int products;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PricingMySqlTest.class, AuthSettings.defaults(), PricingMySqlTest::seed);
    for (String u : List.of("U1", "U2")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    clerk = stack.login("U2", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());
    today = LocalDate.now(ZoneId.of("America/Toronto"));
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

  private static void seed(Statement st) throws SQLException {
    st.execute("INSERT INTO currencies (id, code, name, is_enabled, version, created_at, updated_at) VALUES (1, 'CAD', 'Canadian dollar', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("""
        INSERT INTO companies (id, code, is_enabled, base_currency_code, version, default_language, time_zone, created_at, updated_at, country_code) VALUES
          (1, 'ACME', TRUE, 'CAD', 0, 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA'), (2, 'OTHER', TRUE, 'CAD', 0, 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA')""");
    st.execute("INSERT INTO units_of_measure (id, code, description, version, created_at, updated_at, is_enabled) VALUES (1, 'UN', 'Unit', 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE)");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'U1', 'Admin', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 1, 'U2', 'Clerk', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES (1, 1, TRUE, UTC_TIMESTAMP()), (1, 2, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP())");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (11, 'PRICING_CLERK', 'Clerk', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("""
        INSERT INTO role_permissions (role_id, permission) VALUES
          (11, 'pricing.priceChange.read'), (11, 'pricing.priceChange.create'),
          (11, 'pricing.priceChange.update'), (11, 'pricing.price.read')""");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at)
        SELECT 1, c.id, r.id, UTC_TIMESTAMP() FROM roles r, companies c WHERE r.code = 'ADMINISTRATOR'""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES (2, 1, 11, UTC_TIMESTAMP())");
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

  private static void assertAmount(String expected, JsonNode actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(actual.asText())),
        "expected " + expected + ", got " + actual);
  }

  /** A new product of ACME at {@code price}, cost {@code cost} (null: none), in HW. */
  private static long product(String price, String cost) throws Exception {
    return product(price, cost, category);
  }

  private static long product(String price, String cost, long categoryId) throws Exception {
    products++;
    String costField = cost == null ? "" : ", \"unitCost\": \"" + cost + "\"";
    return id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-%d", "name": "Product %d", "unitAmount": "%s", "currencyId": %d, "unitOfMeasureId": 1,
         "productCategoryId": %d%s}""".formatted(products, products, price, CAD, categoryId, costField), admin)));
  }

  private static long newCategory(String code) throws Exception {
    return id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"%s\",\"description\":\"%s\"}".formatted(code, code), admin)));
  }

  private static HttpResponse<String> fill(long changeId, String action, String body, String token)
      throws Exception {
    return send("POST", CHANGES + "/" + changeId + "/" + action, body, token);
  }

  private static List<String> newPrices(JsonNode change) {
    List<String> out = new ArrayList<>();
    change.get("lines").forEach(l -> out.add(new BigDecimal(l.get("newPrice").asText()).stripTrailingZeros()
        .toPlainString()));
    return out;
  }

  /** The product's first price as if it had been created on 2026-01-01. */
  private static void createdLongAgo(long productId) {
    uow.run(u -> Jdbc.update(u, "UPDATE product_prices SET starts_on = '2026-01-01' WHERE product_id = ?",
        productId));
  }

  private static JsonNode draft(LocalDate date, String lines, String token) throws Exception {
    return ok(201, send("POST", CHANGES, """
        {"effectiveDate": "%s", "description": "Test", "lines": [%s]}""".formatted(date, lines), token));
  }

  private static String line(long productId, String newPrice) {
    return "{\"productId\": %d, \"newPrice\": \"%s\"}".formatted(productId, newPrice);
  }

  private static HttpResponse<String> action(long changeId, String action, String token) throws Exception {
    return send("POST", CHANGES + "/" + changeId + "/" + action, "", token);
  }

  /** The product's price history, newest first, as the list answers it. */
  private static JsonNode history(long productId) throws Exception {
    return ok(200, send("QUERY", "/pricing/prices", """
        {"where": {"field": "productId", "op": "equals", "value": %d}}""".formatted(productId), admin)).get("data");
  }

  private static BigDecimal unitAmount(long productId) throws Exception {
    return new BigDecimal(ok(200, send("GET", "/masterdata/products/" + productId, null, admin))
        .get("unitAmount").asText());
  }

  private static Map<Long, Price> prices(long companyId, List<Long> productIds, LocalDate date) {
    PricingApi api = stack.services().get(PricingApi.class);
    return uow.executeReadOnly(u -> api.prices(u, companyId, productIds, date));
  }

  private static List<String> warnings(JsonNode calculated) {
    List<String> out = new ArrayList<>();
    calculated.get("warnings").forEach(w -> out.add(w.get("field").asText() + ":" + w.get("code").asText()));
    return out;
  }

  private static Map<String, String> fieldErrors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    Map<String, String> out = new java.util.TreeMap<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.put(e.get("field").asText(), e.get("code").asText()));
    return out;
  }

  private static void runJob() throws Exception {
    Scheduler scheduler = stack.services().get(Scheduler.class);
    scheduler.jobType(PriceChangeApplyService.JOB_KEY).orElseThrow().job().execute(new JobContext() {
      @Override public long runId() { return 0; }
      @Override public long scheduleId() { return 0; }
      @Override public String scheduleName() { return "test"; }
      @Override public String jobKey() { return PriceChangeApplyService.JOB_KEY; }
      @Override public TriggerType trigger() { return TriggerType.MANUAL; }
      @Override public int attempt() { return 1; }
      @Override public Instant scheduledFor() { return Instant.now(); }
      @Override public OptionalLong companyId() { return OptionalLong.empty(); }
      @Override public OptionalLong requestedBy() { return OptionalLong.empty(); }
      @Override public RequestContext requestContext() { return new RequestContext("job-test", 1, 0, Set.of()); }
      @Override public JsonNode parameters() { return JsonNodeFactory.instance.objectNode(); }
      @Override public boolean isCancelled() { return false; }
      @Override public void throwIfCancelled() { }
      @Override public void setResultSummary(String summary) { }
    });
  }

  // ---- a product's prices ----

  @Test
  void aNewProductGetsItsFirstPriceAndThePriceIsNoLongerPatched() throws Exception {
    long p = product("19.9900", null);
    JsonNode rows = history(p);
    assertEquals(1, rows.size());
    JsonNode first = rows.get(0);
    assertEquals("REGULAR", first.get("priceType").asText());
    assertEquals("INITIAL", first.get("sourceType").asText());
    assertAmount("19.99", first.get("unitPrice"));
    assertEquals(today.toString(), first.get("startsOn").asText());
    assertTrue(first.get("endsOn").isNull());

    assertEquals(Map.of("unitAmount", "READ_ONLY", "currencyId", "READ_ONLY"), fieldErrors(send("PATCH",
        "/masterdata/products/" + p, "{\"version\": 0, \"unitAmount\": \"25\", \"currencyId\": 1}", admin)));
    assertEquals(200, send("PATCH", "/masterdata/products/" + p, "{\"version\": 0, \"name\": \"Renamed\"}", admin)
        .statusCode());
  }

  // ---- drafts ----

  @Test
  void aDraftShowsWhatItChangesAndWarns() throws Exception {
    long cheap = product("10.0000", "8.000000");
    long same = product("5.0000", null);
    JsonNode change = draft(today.plusDays(7), line(cheap, "7.5") + ", " + line(same, "5"), admin);
    assertEquals("DRAFT", change.get("status").asText());
    assertTrue(change.get("changeNo").isNull());
    JsonNode l0 = change.get("lines").get(0);
    assertEquals(1, l0.get("lineNo").asLong());
    assertEquals(CAD, l0.get("currencyId").asLong());
    assertAmount("10", l0.get("currentPrice"));
    assertAmount("-25", l0.get("changePercent"));
    assertAmount("8", l0.get("unitCost"));
    assertAmount("-6.67", l0.get("marginPercent"));

    JsonNode calculated = ok(200, send("POST", CHANGES + "/" + id(change) + "/calculate", "{}", admin));
    assertEquals(List.of("lines[0].newPrice:BELOW_COST", "lines[1].newPrice:NO_CHANGE"), warnings(calculated));

    JsonNode past = ok(200, send("POST", CHANGES + "/calculate", """
        {"effectiveDate": "%s", "lines": [%s]}""".formatted(today.minusDays(1), line(same, "6")), admin));
    assertEquals(List.of("effectiveDate:DATE_IN_PAST"), warnings(past));

    assertEquals(Map.of("lines[1].productId", "DUPLICATE_PRODUCT"), fieldErrors(send("POST", CHANGES, """
        {"effectiveDate": "%s", "lines": [%s, %s]}""".formatted(today, line(same, "6"), line(same, "7")), admin)));
    assertEquals(Map.of("lines", "NO_LINES"), fieldErrors(send("POST", CHANGES, """
        {"effectiveDate": "%s", "lines": []}""".formatted(today), admin)));
  }

  @Test
  void aDraftCountsApprovedChangesNotYetInEffect() throws Exception {
    long p = product("10.0000", null);
    long first = id(draft(today.plusDays(5), line(p, "12"), admin));
    ok(200, action(first, "approve", admin));
    JsonNode later = draft(today.plusDays(10), line(p, "13"), admin);
    assertAmount("12", later.get("lines").get(0).get("currentPrice"));
    JsonNode earlier = draft(today.plusDays(2), line(p, "11"), admin);
    assertAmount("10", earlier.get("lines").get(0).get("currentPrice"));
  }

  // ---- approval ----

  @Test
  void approvingAFutureChangeNumbersAndLocksItWithoutChangingPricesYet() throws Exception {
    long p = product("10.0000", null);
    JsonNode change = draft(today.plusDays(3), line(p, "12"), clerk);
    long id = id(change);

    assertEquals(403, action(id, "approve", clerk).statusCode());
    JsonNode approved = ok(200, action(id, "approve", admin));
    assertEquals("APPROVED", approved.get("status").asText());
    assertTrue(approved.get("changeNo").asText().matches("PC-\\d{6}"), approved.get("changeNo").asText());
    assertEquals(1, approved.get("approvedBy").asLong());
    assertTrue(approved.get("appliedAt").isNull());

    assertEquals(0, new BigDecimal("10").compareTo(unitAmount(p)));
    assertEquals(1, history(p).size());
    assertEquals(0, new BigDecimal("10").compareTo(prices(1, List.of(p), today.plusDays(5)).get(p).unitPrice()));

    // locked: no change, no delete, no second approval
    assertEquals(409, send("PATCH", CHANGES + "/" + id, "{\"version\": 1, \"description\": \"x\"}", admin)
        .statusCode());
    assertEquals(409, send("DELETE", CHANGES + "/" + id + "?version=1", null, admin).statusCode());
    HttpResponse<String> again = action(id, "approve", admin);
    assertEquals(409, again.statusCode(), again.body());
    assertEquals("NOT_A_DRAFT", MySqlTestStack.json(again).get("code").asText());
    assertEquals("APPROVED", MySqlTestStack.json(again).get("current").get("status").asText());
  }

  @Test
  void approvingAChangeDatedTodayAppliesItAtOnce() throws Exception {
    long p = product("10.0000", null);
    createdLongAgo(p);
    long id = id(draft(today, line(p, "12.5"), admin));
    JsonNode applied = ok(200, action(id, "approve", admin));
    assertEquals("APPLIED", applied.get("status").asText());
    assertAmount("10", applied.get("lines").get(0).get("currentPrice"));
    assertAmount("25", applied.get("lines").get(0).get("changePercent"));

    assertEquals(0, new BigDecimal("12.5").compareTo(unitAmount(p)));
    JsonNode rows = history(p);
    assertEquals(2, rows.size());
    assertEquals("PRICE_CHANGE", rows.get(0).get("sourceType").asText());
    assertEquals(id, rows.get(0).get("sourceId").asLong());
    assertEquals(today.toString(), rows.get(0).get("startsOn").asText());
    assertEquals(today.minusDays(1).toString(), rows.get(1).get("endsOn").asText());

    // the price by date: the old one before today, the new one from today
    assertEquals(0, new BigDecimal("10").compareTo(prices(1, List.of(p), today.minusDays(1)).get(p).unitPrice()));
    Price now = prices(1, List.of(p), today).get(p);
    assertEquals(0, new BigDecimal("12.5").compareTo(now.unitPrice()));
    assertEquals(PriceSource.PRICE_CHANGE, now.source());
    assertEquals(id, now.sourceId());
    // before the first price: the first price
    assertEquals(0, new BigDecimal("10").compareTo(prices(1, List.of(p), LocalDate.of(2020, 1, 1)).get(p)
        .unitPrice()));

    // the product's history names the change
    JsonNode productHistory = ok(200, send("GET", "/masterdata/products/" + p + "/history", null, admin));
    assertTrue(productHistory.toString().contains(applied.get("changeNo").asText()), productHistory.toString());
  }

  @Test
  void aSecondChangeTheSameDayWins() throws Exception {
    long p = product("10.0000", null);
    createdLongAgo(p);
    ok(200, action(id(draft(today, line(p, "12"), admin)), "approve", admin));
    ok(200, action(id(draft(today, line(p, "11"), admin)), "approve", admin));
    assertEquals(0, new BigDecimal("11").compareTo(prices(1, List.of(p), today).get(p).unitPrice()));
    assertEquals(0, new BigDecimal("11").compareTo(unitAmount(p)));
    assertEquals(3, history(p).size());
  }

  @Test
  void approvalRefusesAPastDateAndAnotherChangeOfTheSameDate() throws Exception {
    long p = product("10.0000", null);
    long past = id(draft(today.minusDays(1), line(p, "11"), admin));
    assertEquals(Map.of("effectiveDate", "DATE_IN_PAST"), fieldErrors(action(past, "approve", admin)));

    LocalDate date = today.plusDays(4);
    long first = id(draft(date, line(p, "12"), admin));
    JsonNode firstApproved = ok(200, action(first, "approve", admin));
    long second = id(draft(date, line(p, "13"), admin));
    HttpResponse<String> conflict = action(second, "approve", admin);
    assertEquals(409, conflict.statusCode(), conflict.body());
    JsonNode problem = MySqlTestStack.json(conflict);
    assertEquals("CONFLICTING_CHANGE", problem.get("code").asText());
    assertTrue(problem.get("detail").asText().contains(firstApproved.get("changeNo").asText()), problem.toString());

    // once the first is cancelled, the second goes through
    JsonNode cancelled = ok(200, action(first, "cancel", admin));
    assertEquals("CANCELLED", cancelled.get("status").asText());
    assertEquals(1, cancelled.get("cancelledBy").asLong());
    assertEquals("APPROVED", ok(200, action(second, "approve", admin)).get("status").asText());

    HttpResponse<String> cancelDraft = action(past, "cancel", admin);
    assertEquals(409, cancelDraft.statusCode(), cancelDraft.body());
    assertEquals("NOT_APPROVED", MySqlTestStack.json(cancelDraft).get("code").asText());
  }

  // ---- the job ----

  @Test
  void theJobAppliesWhatCameDueAndLeavesTheRest() throws Exception {
    long p = product("10.0000", null);
    createdLongAgo(p);
    long due = id(draft(today.plusDays(1), line(p, "14"), admin));
    ok(200, action(due, "approve", admin));
    long later = id(draft(today.plusDays(30), line(p, "16"), admin));
    ok(200, action(later, "approve", admin));
    // as if a day had passed
    uow.run(u -> Jdbc.update(u, "UPDATE price_changes SET effective_date = ? WHERE id = ?", today, due));

    runJob();

    assertEquals("APPLIED", ok(200, send("GET", CHANGES + "/" + due, null, admin)).get("status").asText());
    assertEquals("APPROVED", ok(200, send("GET", CHANGES + "/" + later, null, admin)).get("status").asText());
    assertEquals(0, new BigDecimal("14").compareTo(unitAmount(p)));
    assertEquals(0, new BigDecimal("14").compareTo(prices(1, List.of(p), today).get(p).unitPrice()));

    runJob(); // nothing more to do
    assertEquals(2, history(p).size());
  }

  // ---- documents ----

  @Test
  void anInvoiceLineTakesThePriceOnTheInvoiceDate() throws Exception {
    long p = product("10.0000", null);
    createdLongAgo(p);
    ok(200, action(id(draft(today, line(p, "12"), admin)), "approve", admin));
    long customer = id(ok(201, send("POST", "/masterdata/customers",
        "{\"name\":\"Buyer\",\"currencyId\":1,\"countryCode\":\"CA\",\"provinceCode\":\"QC\",\"postalCode\":\"H2X 1Y4\"}",
        admin)));
    JsonNode before = ok(200, send("POST", "/sales/invoices/calculate", """
        {"customerId": %d, "invoiceDate": "%s", "lines": [{"productId": %d, "quantity": "1"}]}"""
        .formatted(customer, today.minusDays(3), p), admin));
    assertAmount("10", before.get("document").get("lines").get(0).get("unitPrice"));
    JsonNode after = ok(200, send("POST", "/sales/invoices/calculate", """
        {"customerId": %d, "invoiceDate": "%s", "lines": [{"productId": %d, "quantity": "1"}]}"""
        .formatted(customer, today, p), admin));
    assertAmount("12", after.get("document").get("lines").get(0).get("unitPrice"));
  }

  // ---- fill actions and shelf labels ----

  @Test
  void addingACategoryAddsItsEnabledProductsAtTheirCurrentPrice() throws Exception {
    long tools = newCategory("TOOLS");
    long hammer = product("10.0000", null, tools);
    long saw = product("20.0000", null, tools);
    long old = product("30.0000", null, tools);
    ok(200, send("PATCH", "/masterdata/products/" + old, "{\"version\": 0, \"isEnabled\": false}", admin));
    product("40.0000", null); // HW
    JsonNode change = draft(today.plusDays(4), line(hammer, "11"), clerk);
    long id = id(change);

    JsonNode filled = ok(200, fill(id, "add-category", "{\"productCategoryId\": %d, \"version\": %d}"
        .formatted(tools, change.get("version").asLong()), clerk));
    JsonNode lines = filled.get("lines");
    assertEquals(2, lines.size(), lines.toString());
    assertEquals(hammer, lines.get(0).get("productId").asLong());
    assertAmount("11", lines.get(0).get("newPrice")); // kept as it was
    assertEquals(saw, lines.get(1).get("productId").asLong());
    assertEquals(2, lines.get(1).get("lineNo").asLong());
    assertAmount("20", lines.get(1).get("currentPrice"));
    assertAmount("20", lines.get(1).get("newPrice")); // starts at the current price
    assertEquals(change.get("version").asLong() + 1, filled.get("version").asLong());

    // nothing left to add; a missing category; a stale version carries the change as it is now
    assertEquals(Map.of("productCategoryId", "NO_PRODUCTS"),
        fieldErrors(fill(id, "add-category", "{\"productCategoryId\": %d}".formatted(tools), clerk)));
    assertEquals(Map.of("productCategoryId", "REQUIRED"), fieldErrors(fill(id, "add-category", "{}", clerk)));
    HttpResponse<String> stale = fill(id, "add-category", "{\"productCategoryId\": %d, \"version\": 0}"
        .formatted(category), clerk);
    assertEquals(409, stale.statusCode(), stale.body());
    assertEquals(2, MySqlTestStack.json(stale).get("current").get("lines").size());
    // a line added by hand without a price starts at the current one too
    JsonNode byHand = draft(today.plusDays(4), "{\"productId\": %d}".formatted(saw), admin);
    assertAmount("20", byHand.get("lines").get(0).get("newPrice"));
  }

  @Test
  void adjustingPricesTakesAPercentageOfTheCurrentPriceThenTheEnding() throws Exception {
    long paint = newCategory("PAINT");
    long a = product("10.0000", null);
    long b = product("20.0000", null, paint);
    long c = product("7.5000", null);
    long id = id(draft(today.plusDays(6), line(a, "1") + ", " + line(b, "1") + ", " + line(c, "1"), admin));

    JsonNode up = ok(200, fill(id, "adjust-prices", "{\"percent\": \"5\", \"ending\": \"0.99\"}", clerk));
    assertEquals(List.of("10.99", "21.99", "7.99"), newPrices(up)); // 10.50, 21.00, 7.88 up to .99
    // again: still from the current price, so it doesn't compound
    assertEquals(List.of("10.99", "21.99", "7.99"),
        newPrices(ok(200, fill(id, "adjust-prices", "{\"percent\": 5, \"ending\": 0.99}", clerk))));
    // no percentage: the new prices as they are, to whole dollars
    assertEquals(List.of("11", "22", "8"), newPrices(ok(200, fill(id, "adjust-prices",
        "{\"ending\": \"0\", \"rounding\": \"NEAREST\"}", clerk))));
    // one category only
    assertEquals(List.of("11", "18", "8"), newPrices(ok(200, fill(id, "adjust-prices",
        "{\"percent\": \"-10\", \"productCategoryId\": %d}".formatted(paint), clerk))));

    assertEquals(Map.of("percent", "REQUIRED"), fieldErrors(fill(id, "adjust-prices", "{}", clerk)));
    assertEquals(Map.of("ending", "TOO_LARGE", "rounding", "INVALID_VALUE"), fieldErrors(fill(id, "adjust-prices",
        "{\"ending\": \"1\", \"rounding\": \"SIDEWAYS\"}", clerk)));
    assertEquals(Map.of("productCategoryId", "NO_LINES"), fieldErrors(fill(id, "adjust-prices",
        "{\"percent\": 1, \"productCategoryId\": %d}".formatted(newCategory("EMPTY")), clerk)));

    ok(200, action(id, "approve", admin));
    HttpResponse<String> approved = fill(id, "adjust-prices", "{\"percent\": 1}", clerk);
    assertEquals(409, approved.statusCode(), approved.body());
    assertEquals("NOT_A_DRAFT", MySqlTestStack.json(approved).get("code").asText());
    assertEquals("APPROVED", MySqlTestStack.json(approved).get("current").get("status").asText());
  }

  @Test
  void shelfLabelsPrintOnceTheChangeIsApproved() throws Exception {
    long p = product("10.0000", null);
    long screw = product("0.0500", null);
    ok(201, send("POST", "/masterdata/product-barcodes",
        "{\"productId\": %d, \"barcode\": \"036000291452\"}".formatted(p), admin));
    long id = id(draft(today.plusDays(2), line(p, "12.5") + ", " + line(screw, "0.045"), admin));
    HttpResponse<String> draftPdf = send("GET", CHANGES + "/" + id + "/pdf", null, admin);
    assertEquals(409, draftPdf.statusCode(), draftPdf.body());
    assertEquals("NOT_APPROVED_YET", MySqlTestStack.json(draftPdf).get("code").asText());
    // _meta.can.print says the same before it is offered
    assertFalse(ok(200, send("GET", CHANGES + "/" + id, null, admin)).get("_meta").get("can").get("print")
        .asBoolean());
    String changeNo = ok(200, action(id, "approve", admin)).get("changeNo").asText();
    assertTrue(ok(200, send("GET", CHANGES + "/" + id, null, admin)).get("_meta").get("can").get("print")
        .asBoolean());

    var print = new PriceChangeLabelsService(stack.services().get(
        com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints.class),
        com.lesconstructionssapete.stempyerpserver.platform.web.Document.of(PriceChange.DEF)
            .collection(PriceChange.LINES_REL),
        stack.services().get(com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.class), uow);
    var language = com.lesconstructionssapete.stempyerpserver.platform.i18n.Language.FR;
    // only the change's read permission: the labels don't need the products' or currencies'
    var rc = new RequestContext("print-test", 1, 1, Set.of("pricing.priceChange.read"), language);
    var printed = print.print(rc, id, new com.lesconstructionssapete.stempyerpserver.platform.web.DocumentPrint.Context(
        language, new com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfFormats(language),
        stack.services().get(com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages.class),
        stack.services().get(com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages.class), null, "Admin",
        Instant.parse("2026-12-06T15:00:00Z")));
    assertEquals("Étiquettes de tablette " + changeNo, printed.fileTitle());
    String body = printed.page().bodyHtml();
    for (String s : List.of("Product " + (products - 1), "12,50\u00a0$", "0,045\u00a0$", "<svg", "Prix en vigueur le",
        "<div class=\"code\">036000291452</div>")) {
      assertTrue(body.contains(s), s + " in " + body);
    }
    assertEquals(2, body.split("class=\"label\"", -1).length - 1);

    assumeGotenberg();
    HttpResponse<byte[]> pdf = stack.sendForBytes("GET", CHANGES + "/" + id + "/pdf", null, clerk);
    assertEquals(200, pdf.statusCode(), new String(pdf.body()));
    try (var doc = org.apache.pdfbox.Loader.loadPDF(pdf.body())) {
      String text = new org.apache.pdfbox.text.PDFTextStripper().getText(doc);
      assertTrue(text.contains("12,50") && text.contains("0,045") && text.contains("P-" + (products - 1)), text);
    }
  }

  /** The PDF tests need the dev Gotenberg (./dev deps up); skipped without it unless -Dtests.requirePdf=true. */
  private static void assumeGotenberg() {
    String url = System.getenv().getOrDefault("PDF_URL", "http://127.0.0.1:3000");
    boolean up;
    try {
      up = java.net.http.HttpClient.newHttpClient().send(java.net.http.HttpRequest.newBuilder(
          java.net.URI.create(url + "/health")).timeout(java.time.Duration.ofSeconds(3)).build(),
          HttpResponse.BodyHandlers.discarding()).statusCode() == 200;
    } catch (java.io.IOException | InterruptedException e) {
      up = false;
    }
    if (!up && Boolean.getBoolean("tests.requirePdf")) {
      throw new IllegalStateException("Gotenberg is required (tests.requirePdf) but not reachable at " + url);
    }
    org.junit.jupiter.api.Assumptions.assumeTrue(up, "Gotenberg not reachable at " + url);
  }

  // ---- companies and permissions ----

  @Test
  void anotherCompanysProductsAndChangesStayApart() throws Exception {
    long p = product("10.0000", null);
    assertTrue(prices(2, List.of(p), today).isEmpty());
    String body = """
        {"effectiveDate": "%s", "lines": [%s]}""".formatted(today.plusDays(1), line(p, "11"));
    HttpResponse<String> r = stack.send("POST", CHANGES, body, admin, 2L);
    assertEquals(Map.of("lines[0].productId", "INVALID_REFERENCE"), fieldErrors(r));
    long acme = id(draft(today.plusDays(1), line(p, "11"), admin));
    assertEquals(404, stack.send("POST", CHANGES + "/" + acme + "/approve", "", admin,
        2L).statusCode());
    assertEquals(403, send("POST", CHANGES + "/" + acme + "/cancel", "", clerk).statusCode());
  }
}
