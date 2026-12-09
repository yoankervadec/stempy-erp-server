package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;

/**
 * The inventory setup and journals (docs/ARCHITECTURE.md §30.8, §30.9, §30.11
 * step 3) over HTTP, against the real schema: opening balances and
 * adjustments moving stock and posting their GL entry, accounts by product
 * category, the company's negative stock policy, warnings while editing,
 * what a draft refuses, a posted journal locked, a setup missing accounts.
 *
 * Books of ACME (2026): 1300 Inventory and 1310 Hardware inventory (control
 * accounts), 5000 COGS, 5100 Inventory adjustments, 3900 Opening balance
 * equity. Category HW posts to 1310. Setup policy BLOCK.
 *
 * Locations of ACME: 1 WH-STOCK (no policy: the company's BLOCK), 2
 * MTL-FLOOR (WARN). Company 2 (OTHER) has a location and a product, and no
 * setup. U1 administrates both; U2 drafts ACME's journals but may not post.
 */
class InventoryJournalMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PATH = "/inventory/journals";
  private static final long WH = 1, FLOOR = 2, OTHER_LOCATION = 3;
  private static final long OTHER_COMPANY = 2, OTHER_PRODUCT = 90;
  private static final String DATE = "2026-11-15";

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin;
  private static String clerk;
  private static long inventory, hardwareInventory, cogs, adjustments, opening;
  private static long hardware, tools;
  private static long setup;
  private static int products;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(InventoryJournalMySqlTest.class, AuthSettings.defaults(),
        InventoryJournalMySqlTest::seed);
    for (String u : List.of("U1", "U2")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    clerk = stack.login("U2", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());

    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\":\"2026-01-01\"}", admin));
    inventory = account("1300", "ASSET", ",\"manualPosting\":false");
    hardwareInventory = account("1310", "ASSET", ",\"manualPosting\":false");
    cogs = account("5000", "EXPENSE", "");
    adjustments = account("5100", "EXPENSE", "");
    opening = account("3900", "EQUITY", "");
    hardware = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"HW\",\"description\":\"Hardware\"}", admin)));
    tools = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"TOOLS\",\"description\":\"Tools\"}", admin)));
    setup = id(ok(201, send("POST", "/inventory/setup", """
        {"inventoryAccountId": %d, "cogsAccountId": %d, "adjustmentAccountId": %d, "openingAccountId": %d,
         "negativePolicy": "BLOCK", "categoryAccounts": [{"productCategoryId": %d, "inventoryAccountId": %d}]}"""
        .formatted(inventory, cogs, adjustments, opening, hardware, hardwareInventory), admin)));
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
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (11, 'STOCK_CLERK', 'Clerk', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("""
        INSERT INTO role_permissions (role_id, permission) VALUES
          (11, 'inventory.journal.read'), (11, 'inventory.journal.create'), (11, 'inventory.journal.update')""");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at)
        SELECT 1, c.id, r.id, UTC_TIMESTAMP() FROM roles r, companies c WHERE r.code = 'ADMINISTRATOR'""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES (2, 1, 11, UTC_TIMESTAMP())");
    st.execute("""
        INSERT INTO sites (id, company_id, code, name, kind, created_by, updated_by, version, country_code, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'WH', 'Warehouse', 'WAREHOUSE', 1, 1, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 1, 'MTL', 'Montreal', 'STORE', 1, 1, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (3, 2, 'O-WH', 'Their warehouse', 'WAREHOUSE', 1, 1, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 1, 'WH-STOCK', 'Stock', 'STOCK', TRUE, NULL, 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (2, 1, 2, 'MTL-FLOOR', 'Floor', 'DISPLAY', TRUE, 'WARN', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (3, 2, 3, 'O-STOCK', 'Their stock', 'STOCK', TRUE, NULL, 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("""
        INSERT INTO product_categories (id, company_id, code, description, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (90, 2, 'X', 'Theirs', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("""
        INSERT INTO products (id, company_id, product_no, name, type, unit_of_measure_id, unit_amount, currency_id,
                              product_category_id, created_by, updated_by, version, tax_category_code, costing_method, is_enabled, created_at, updated_at) VALUES
          (90, 2, 'O-1', 'Their product', 'INVENTORY', 1, 1, 1, 90, 1, 1, 0, 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static void refused(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static long account(String no, String type, String more) throws Exception {
    return id(ok(201, send("POST", "/gl/accounts",
        "{\"accountNo\":\"%s\",\"name\":\"Account %s\",\"accountType\":\"%s\"%s}".formatted(no, no, type, more),
        admin)));
  }

  /** A new inventory product of the category; {@code more} adds fields (with a leading comma). */
  private static long product(long category, String more) throws Exception {
    products++;
    return id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "J-%d", "name": "Product %d", "unitAmount": "10", "currencyId": 1, "unitOfMeasureId": 1,
         "productCategoryId": %d%s}""".formatted(products, products, category, more), admin)));
  }

  private static String line(String type, long product, long location, String quantity, String unitCost) {
    return "{\"lineType\": \"%s\", \"productId\": %d, \"locationId\": %d, \"quantity\": \"%s\"%s}".formatted(type,
        product, location, quantity, unitCost == null ? "" : ", \"unitCost\": \"" + unitCost + "\"");
  }

  private static String body(String... lines) {
    return "{\"postingDate\": \"%s\", \"description\": \"Count\", \"lines\": [%s]}".formatted(DATE,
        String.join(", ", lines));
  }

  private static long draft(String... lines) throws Exception {
    return id(ok(201, send("POST", PATH, body(lines), admin)));
  }

  private static JsonNode post(long journal) throws Exception {
    return ok(200, send("POST", PATH + "/" + journal + "/post", null, admin));
  }

  /** The GL entry's lines: account number -> debit (above zero) or credit (below). */
  private static Map<String, BigDecimal> glLines(long entryId) {
    Map<String, BigDecimal> out = new TreeMap<>();
    uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT a.account_no, l.debit - l.credit FROM gl_journal_lines l JOIN gl_accounts a ON a.id = l.account_id
        WHERE l.entry_id = ?""", rs -> Map.entry(rs.getString(1), rs.getBigDecimal(2)), entryId))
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

  private static List<String> problems(JsonNode list) {
    List<String> out = new ArrayList<>();
    list.forEach(p -> out.add(p.get("field").asText() + ":" + p.get("code").asText()));
    return out;
  }

  private static BigDecimal onHand(long product, long location) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT on_hand FROM inventory_balances WHERE product_id = ? AND location_id = ?",
        rs -> rs.getBigDecimal(1), product, location)).orElse(BigDecimal.ZERO);
  }

  private static void assertAmount(String expected, JsonNode actual) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(actual.asText())),
        () -> "expected " + expected + ", got " + actual);
  }

  // ---- posting ----

  @Test
  void openingBalancesMoveTheStockAndPostOneEntryByCategory() throws Exception {
    long bolts = product(hardware, "");
    long saw = product(tools, "");
    long journal = draft(line("OPENING", bolts, WH, "10", "4"), line("OPENING", saw, FLOOR, "5", "2.5"));
    JsonNode posted = post(journal);

    assertEquals("POSTED", posted.get("status").asText());
    assertTrue(posted.get("journalNo").asText().matches("IJ-\\d{6}"), posted.toString());
    assertAmount("52.50", posted.get("totalValue"));
    assertAmount("40.00", posted.get("lines").get(0).get("amount"));
    assertAmount("12.50", posted.get("lines").get(1).get("amount"));
    assertTrue(posted.get("lines").get(0).get("entryId").asLong() > 0);
    assertEquals(0, new BigDecimal("10").compareTo(onHand(bolts, WH)));
    assertEquals(0, new BigDecimal("5").compareTo(onHand(saw, FLOOR)));

    // hardware to its own inventory account, the rest to the setup's, against opening equity
    long entry = posted.get("journalEntryId").asLong();
    assertEquals(amounts("1300", "12.50", "1310", "40.00", "3900", "-52.50"), glLines(entry));
    // the ledger knows the entry that carries it, and the entry its source
    assertEquals(List.of(entry, entry), uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT v.journal_entry_id FROM inventory_value_entries v JOIN inventory_entries e ON e.id = v.entry_id
        WHERE e.source_type = 'inventory.journal' AND e.source_id = ? ORDER BY v.id""",
        rs -> rs.getLong(1), journal)));
    assertEquals(posted.get("journalNo").asText(), uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT source_no FROM gl_journal_entries WHERE id = ? AND source_type = 'inventory.journal'",
        rs -> rs.getString(1), entry)).orElseThrow());
  }

  @Test
  void adjustmentsGoBothWaysAgainstTheAdjustmentAccount() throws Exception {
    long nails = product(tools, "");
    post(draft(line("OPENING", nails, WH, "10", "3")));
    JsonNode posted = post(draft(line("ADJUSTMENT", nails, WH, "4", "4.5"),
        line("ADJUSTMENT", nails, WH, "-7", null)));
    // in at 18.00 (average now 48 / 14), out 7 at that average
    assertAmount("18.00", posted.get("lines").get(0).get("amount"));
    assertAmount("-24.00", posted.get("lines").get(1).get("amount"));
    assertAmount("-6.00", posted.get("totalValue"));
    assertEquals(amounts("1300", "-6.00", "5100", "6.00"), glLines(posted.get("journalEntryId").asLong()));
  }

  @Test
  void stockThatFillsStockSoldBelowZeroAdjustsCostOfGoodsSold() throws Exception {
    long glue = product(tools, ",\"unitCost\": \"5\"");
    JsonNode out = post(draft(line("ADJUSTMENT", glue, FLOOR, "-3", null))); // the floor warns, at the fallback
    assertAmount("-15.00", out.get("totalValue"));
    JsonNode in = post(draft(line("ADJUSTMENT", glue, FLOOR, "5", "6")));
    // 30.00 in, of which 18.00 fills what went out at 15.00: 3.00 more cost of goods sold
    assertAmount("27.00", in.get("lines").get(0).get("amount"));
    assertEquals(amounts("1300", "27.00", "5000", "3.00", "5100", "-30.00"),
        glLines(in.get("journalEntryId").asLong()));
  }

  @Test
  void aJournalAtNoCostPostsNoEntry() throws Exception {
    long samples = product(tools, "");
    JsonNode posted = post(draft(line("OPENING", samples, WH, "3", "0")));
    assertEquals("POSTED", posted.get("status").asText());
    assertTrue(posted.get("journalEntryId").isNull());
    assertAmount("0", posted.get("totalValue"));
  }

  // ---- negative stock ----

  @Test
  void theCompanysPolicyBlocksWhereTheLocationHasNoneAndEditingWarns() throws Exception {
    long tape = product(tools, "");
    post(draft(line("OPENING", tape, WH, "2", "1"), line("OPENING", tape, FLOOR, "2", "1")));

    JsonNode calculated = ok(200, send("POST", PATH + "/calculate", body(line("ADJUSTMENT", tape, WH, "-1", null),
        line("ADJUSTMENT", tape, WH, "-2", null), line("ADJUSTMENT", tape, FLOOR, "-3", null)), admin));
    // the journal's own earlier lines count
    assertEquals(List.of("lines[1].quantity:INSUFFICIENT_STOCK", "lines[2].quantity:NEGATIVE_STOCK"),
        problems(calculated.get("warnings")));

    long blocked = draft(line("ADJUSTMENT", tape, FLOOR, "-3", null), line("ADJUSTMENT", tape, WH, "-3", null));
    refused(409, "INSUFFICIENT_STOCK", send("POST", PATH + "/" + blocked + "/post", null, admin));
    JsonNode still = ok(200, send("GET", PATH + "/" + blocked, null, admin));
    assertEquals("DRAFT", still.get("status").asText());
    assertTrue(still.get("journalNo").isNull());
    assertEquals(0, new BigDecimal("2").compareTo(onHand(tape, FLOOR))); // the line that passed rolled back too
  }

  // ---- drafts ----

  @Test
  void aDraftRefusesWhatCouldNeverPost() throws Exception {
    long rope = product(tools, "");
    long service = product(tools, ",\"type\": \"SERVICE\"");
    HttpResponse<String> r = send("POST", PATH, body(line("OPENING", rope, WH, "-1", null),
        line("ADJUSTMENT", rope, WH, "-1", "2"), line("ADJUSTMENT", rope, WH, "0", null),
        line("ADJUSTMENT", service, WH, "1", "1")), admin);
    assertEquals(422, r.statusCode(), r.body());
    assertEquals(List.of("lines[0].quantity:MUST_BE_POSITIVE", "lines[1].unitCost:NOT_INCOMING",
        "lines[2].quantity:ZERO", "lines[3].productId:NOT_AN_INVENTORY_PRODUCT"), problems(MySqlTestStack.json(r).get("errors")).stream().sorted()
        .toList());
    refused(422, "VALIDATION_FAILED", send("POST", PATH, body(), admin));
    // another company's location, as if it didn't exist
    HttpResponse<String> theirs = send("POST", PATH, body(line("ADJUSTMENT", rope, OTHER_LOCATION, "1", "1")), admin);
    assertEquals(422, theirs.statusCode(), theirs.body());
    assertEquals(List.of("lines[0].locationId:INVALID_REFERENCE"), problems(MySqlTestStack.json(theirs).get("errors")));
  }

  @Test
  void aPostedJournalIsLockedAndOnlyPosterCanPost() throws Exception {
    long chain = product(tools, "");
    long journal = id(ok(201, send("POST", PATH, body(line("OPENING", chain, WH, "1", "1")), clerk)));
    assertEquals(403, send("POST", PATH + "/" + journal + "/post", null, clerk).statusCode());
    JsonNode posted = post(journal);
    refused(409, "ALREADY_POSTED", send("POST", PATH + "/" + journal + "/post", null, admin));
    long version = posted.get("version").asLong();
    refused(409, "RECORD_LOCKED", send("PATCH", PATH + "/" + journal,
        "{\"version\": %d, \"description\": \"Changed\"}".formatted(version), admin));
    refused(409, "RECORD_LOCKED", send("DELETE", PATH + "/" + journal + "?version=" + version, null, admin));
    // the stale version: the journal as it is now comes with the refusal
    long other = draft(line("OPENING", chain, WH, "1", "1"));
    HttpResponse<String> stale = send("POST", PATH + "/" + other + "/post", "{\"version\": 7}", admin);
    refused(409, "VERSION_CONFLICT", stale);
    assertEquals(other, MySqlTestStack.json(stale).get("current").get("id").asLong());
  }

  // ---- the setup ----

  @Test
  void theSetupIsOnePerCompanyAndWarnsOfOddAccounts() throws Exception {
    refused(409, "INVENTORY_SETUP_EXISTS", send("POST", "/inventory/setup",
        "{\"inventoryAccountId\": %d}".formatted(inventory), admin));
    JsonNode calculated = ok(200, send("POST", "/inventory/setup/" + setup + "/calculate", """
        {"inventoryAccountId": %d, "cogsAccountId": %d, "categoryAccounts": [
          {"productCategoryId": %d, "cogsAccountId": %d}, {"productCategoryId": %d}]}"""
        .formatted(opening, inventory, tools, hardwareInventory, tools), admin));
    assertEquals(List.of("cogsAccountId:WRONG_ACCOUNT_TYPE", "categoryAccounts[0].cogsAccountId:WRONG_ACCOUNT_TYPE",
        "inventoryAccountId:WRONG_ACCOUNT_TYPE", "inventoryAccountId:NOT_A_CONTROL_ACCOUNT").stream().sorted()
        .toList(),
        problems(calculated.get("warnings")).stream().sorted().toList());
    assertEquals(List.of("categoryAccounts[1].productCategoryId:DUPLICATE_CATEGORY"),
        problems(calculated.get("errors")));
  }

  @Test
  void withoutASetupAJournalNamesTheAccountsItLacks() throws Exception {
    long journal = id(ok(201, stack.send("POST", PATH, body(line("OPENING", OTHER_PRODUCT, OTHER_LOCATION, "1",
        "1")), admin, OTHER_COMPANY)));
    HttpResponse<String> r = stack.send("POST", PATH + "/" + journal + "/post", null, admin, OTHER_COMPANY);
    refused(409, "INVENTORY_SETUP_INCOMPLETE", r);
    String detail = MySqlTestStack.json(r).get("detail").asText();
    assertTrue(detail.contains("inventoryAccountId") && detail.contains("openingAccountId")
        && !detail.contains("cogsAccountId"), detail);
  }
}
