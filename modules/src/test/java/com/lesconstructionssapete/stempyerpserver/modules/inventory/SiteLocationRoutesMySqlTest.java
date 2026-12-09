package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;

/**
 * Sites and locations (docs/ARCHITECTURE.md §30.3) on the generic routes,
 * against the real schema: codes, addresses, a site's default location,
 * what each location purpose may be, deletes, permissions.
 *
 * Each test creates its own sites and locations, so they don't depend on order.
 */
class SiteLocationRoutesMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String SITES = "/inventory/sites";
  private static final String LOCATIONS = "/inventory/locations";

  private static MySqlTestStack stack;
  private static String editor; // U1: every site and location permission in ACME (company 1)
  private static String reader; // U2: read only, ACME
  private static String other; // U3: every permission in OTHER (company 2)

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SiteLocationRoutesMySqlTest.class, AuthSettings.defaults(),
        SiteLocationRoutesMySqlTest::seed);
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    editor = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    other = stack.login("U3", PASSWORD);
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
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'U1', 'Editor', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 1, 'U2', 'Reader', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (3, 2, 'U3', 'Other editor', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES (1, 1, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP()), (3, 2, TRUE, UTC_TIMESTAMP())");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (10, 'EDITOR', 'Editor', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (11, 'READER', 'Reader', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("""
        INSERT INTO role_permissions (role_id, permission) VALUES
          (10, 'inventory.site.read'), (10, 'inventory.site.create'),
          (10, 'inventory.site.update'), (10, 'inventory.site.delete'),
          (10, 'inventory.location.read'), (10, 'inventory.location.create'),
          (10, 'inventory.location.update'), (10, 'inventory.location.delete'),
          (11, 'inventory.site.read'), (11, 'inventory.location.read')""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES (1, 1, 10, UTC_TIMESTAMP()), (2, 1, 11, UTC_TIMESTAMP()), (3, 2, 10, UTC_TIMESTAMP())");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
    return stack.send(method, path, body == null ? null : JsonMapperFactory.newObjectMapper().writeValueAsString(body),
        token);
  }

  /** {@code base} with {@code more} added or replaced (null removes one). */
  private static Map<String, Object> with(Map<String, Object> base, Object... more) {
    Map<String, Object> body = new HashMap<>(base);
    for (int i = 0; i < more.length; i += 2) {
      if (more[i + 1] == null) {
        body.remove((String) more[i]);
      } else {
        body.put((String) more[i], more[i + 1]);
      }
    }
    return body;
  }

  private static Map<String, Object> site(String code, Object... more) {
    return with(Map.of("code", code == null ? "" : code, "name", "Site " + code, "kind", "STORE", "countryCode", "CA"), more);
  }

  private static Map<String, Object> location(String code, long siteId, String purpose, Object... more) {
    return with(Map.of("code", code, "name", "Location " + code, "siteId", siteId, "purpose", purpose), more);
  }

  private static JsonNode created(String path, Map<String, Object> body, String token) throws Exception {
    HttpResponse<String> r = send("POST", path, body, token);
    assertEquals(201, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static JsonNode patched(String path, long id, long version, Object... fields) throws Exception {
    HttpResponse<String> r = send("PATCH", path + "/" + id, with(Map.of("version", version), fields), editor);
    assertEquals(200, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static Map<String, String> fieldErrors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    Map<String, String> out = new HashMap<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.put(e.get("field").asText(), e.get("code").asText()));
    return out;
  }

  private static void assertRejected(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText());
  }

  // ---- sites ----

  @Test
  void aNewSiteIsAnEnabledStoreInCanada() throws Exception {
    JsonNode form = MySqlTestStack.json(send("GET", SITES + "/new", null, editor));
    assertEquals("STORE", form.get("kind").asText());
    assertEquals("CA", form.get("countryCode").asText());
    assertTrue(form.get("isEnabled").asBoolean());

    JsonNode row = created(SITES, site("MTL", "kind", "WAREHOUSE", "provinceCode", "QC", "postalCode", "H2X 1Y4"),
        editor);
    assertEquals("WAREHOUSE", row.get("kind").asText());
    assertEquals("CA", row.get("countryCode").asText());
    assertTrue(row.get("defaultLocationId").isNull());
    assertTrue(row.get("isEnabled").asBoolean());
  }

  @Test
  void siteCodesAreRequiredUniqueAndFixed() throws Exception {
    JsonNode row = created(SITES, site("S-UNIQ"), editor);
    assertEquals(Map.of("code", "ALREADY_EXISTS"), fieldErrors(send("POST", SITES, site("S-UNIQ"), editor)));
    assertEquals(Map.of("code", "REQUIRED", "kind", "REQUIRED"),
        fieldErrors(send("POST", SITES, site("S-REQ", "code", null, "kind", null), editor)));
    assertEquals(Map.of("kind", "INVALID_VALUE"), fieldErrors(send("POST", SITES, site("S-K", "kind", "SHOP"), editor)));
    assertEquals(422, send("PATCH", SITES + "/" + row.get("id").asLong(),
        Map.of("version", 0, "code", "S-OTHER"), editor).statusCode());
    created(SITES, site("S-UNIQ"), other); // another company's codes are its own
  }

  @Test
  void aCanadianSiteHasARealProvinceAndPostalCode() throws Exception {
    assertEquals(Map.of("provinceCode", "UNKNOWN_PROVINCE", "postalCode", "INVALID_FORMAT"),
        fieldErrors(send("POST", SITES, site("S-ADDR", "provinceCode", "ZZ", "postalCode", "12345"), editor)));
    JsonNode us = created(SITES, site("S-US", "countryCode", "US", "provinceCode", "NY", "postalCode", "10001"),
        editor);
    // a PATCH of the country alone is checked against the stored province and postal code
    assertEquals(Map.of("provinceCode", "UNKNOWN_PROVINCE", "postalCode", "INVALID_FORMAT"), fieldErrors(send(
        "PATCH", SITES + "/" + us.get("id").asLong(), Map.of("version", 0, "countryCode", "CA"), editor)));
  }

  @Test
  void theDefaultLocationIsAnEnabledLocationOfTheSite() throws Exception {
    long store = created(SITES, site("S-DEF"), editor).get("id").asLong();
    long elsewhere = created(SITES, site("S-DEF2"), editor).get("id").asLong();
    long stock = created(LOCATIONS, location("S-DEF-STOCK", store, "STOCK"), editor).get("id").asLong();
    long foreign = created(LOCATIONS, location("S-DEF2-STOCK", elsewhere, "STOCK"), editor).get("id").asLong();
    long closed = created(LOCATIONS, location("S-DEF-OLD", store, "STOCK", "isEnabled", false), editor)
        .get("id").asLong();
    long theirs = created(LOCATIONS, location("O-STOCK",
        created(SITES, site("O-SITE"), other).get("id").asLong(), "STOCK"), other).get("id").asLong();

    // a new site has no locations of its own yet
    assertEquals(Map.of("defaultLocationId", "LOCATION_OF_ANOTHER_SITE"),
        fieldErrors(send("POST", SITES, site("S-DEF3", "defaultLocationId", stock), editor)));
    String one = SITES + "/" + store;
    assertEquals(Map.of("defaultLocationId", "LOCATION_OF_ANOTHER_SITE"),
        fieldErrors(send("PATCH", one, Map.of("version", 0, "defaultLocationId", foreign), editor)));
    assertEquals(Map.of("defaultLocationId", "LOCATION_DISABLED"),
        fieldErrors(send("PATCH", one, Map.of("version", 0, "defaultLocationId", closed), editor)));
    assertEquals(Map.of("defaultLocationId", "INVALID_REFERENCE"),
        fieldErrors(send("PATCH", one, Map.of("version", 0, "defaultLocationId", theirs), editor)));

    JsonNode row = patched(SITES, store, 0, "defaultLocationId", stock);
    assertEquals(stock, row.get("defaultLocationId").asLong());
  }

  @Test
  void aSiteWithLocationsCannotBeDeleted() throws Exception {
    long site = created(SITES, site("S-DEL"), editor).get("id").asLong();
    JsonNode loc = created(LOCATIONS, location("S-DEL-STOCK", site, "STOCK"), editor);

    assertFalse(MySqlTestStack.json(send("GET", SITES + "/" + site, null, editor))
        .get("_meta").get("can").get("delete").asBoolean());
    assertRejected(409, "RECORD_LOCKED", send("DELETE", SITES + "/" + site + "?version=0", null, editor));

    assertEquals(204, send("DELETE", LOCATIONS + "/" + loc.get("id").asLong() + "?version=0", null, editor)
        .statusCode());
    assertEquals(204, send("DELETE", SITES + "/" + site + "?version=0", null, editor).statusCode());
    // the code stays taken
    assertEquals(Map.of("code", "ALREADY_EXISTS"), fieldErrors(send("POST", SITES, site("S-DEL"), editor)));
  }

  @Test
  void aSiteShowsItsLocationsOnItsPage() throws Exception {
    long site = created(SITES, site("S-PAGE"), editor).get("id").asLong();
    created(LOCATIONS, location("S-PAGE-STOCK", site, "STOCK"), editor);
    created(LOCATIONS, location("S-PAGE-FLOOR", site, "DISPLAY"), editor);

    HttpResponse<String> r = stack.send("QUERY", LOCATIONS,
        "{\"where\": {\"field\": \"site.code\", \"op\": \"equals\", \"value\": \"S-PAGE\"}}", editor);
    assertEquals(200, r.statusCode(), r.body());
    assertEquals(2, MySqlTestStack.json(r).get("data").size());
  }

  // ---- locations ----

  @Test
  void eachPurposeStartsWithItsOwnSellableAndNegativeStockDefaults() throws Exception {
    long site = created(SITES, site("S-PURP"), editor).get("id").asLong();

    JsonNode stock = created(LOCATIONS, location("P-STOCK", site, "STOCK"), editor);
    JsonNode floor = created(LOCATIONS, location("P-FLOOR", site, "DISPLAY"), editor);
    JsonNode defective = created(LOCATIONS, location("P-DEF", site, "DEFECTIVE"), editor);
    JsonNode receiving = created(LOCATIONS, location("P-RECV", site, "RECEIVING"), editor);

    assertTrue(stock.get("isSellable").asBoolean());
    assertTrue(floor.get("isSellable").asBoolean());
    assertFalse(defective.get("isSellable").asBoolean());
    assertFalse(receiving.get("isSellable").asBoolean());
    assertTrue(stock.get("negativePolicy").isNull()); // the company's
    assertEquals("BLOCK", defective.get("negativePolicy").asText());
    assertTrue(receiving.get("negativePolicy").isNull());

    // said in the body: kept
    JsonNode back = created(LOCATIONS, location("P-BACK", site, "STOCK", "isSellable", false, "negativePolicy",
        "ALLOW"), editor);
    assertFalse(back.get("isSellable").asBoolean());
    assertEquals("ALLOW", back.get("negativePolicy").asText());
    JsonNode lenient = created(LOCATIONS, location("P-DEF2", site, "DEFECTIVE", "negativePolicy", "WARN"), editor);
    assertEquals("WARN", lenient.get("negativePolicy").asText());
  }

  @Test
  void defectiveAndReceivingLocationsAreNeverSellable() throws Exception {
    long site = created(SITES, site("S-SELL"), editor).get("id").asLong();
    assertEquals(Map.of("isSellable", "PURPOSE_NOT_SELLABLE"), fieldErrors(send("POST", LOCATIONS,
        location("N-DEF", site, "DEFECTIVE", "isSellable", true), editor)));

    JsonNode floor = created(LOCATIONS, location("N-FLOOR", site, "DISPLAY"), editor);
    // the purpose changed alone is checked against the stored isSellable
    assertEquals(Map.of("isSellable", "PURPOSE_NOT_SELLABLE"), fieldErrors(send("PATCH",
        LOCATIONS + "/" + floor.get("id").asLong(), Map.of("version", 0, "purpose", "RECEIVING"), editor)));
    JsonNode moved = patched(LOCATIONS, floor.get("id").asLong(), 0, "purpose", "RECEIVING", "isSellable", false);
    assertEquals("RECEIVING", moved.get("purpose").asText());
  }

  @Test
  void locationCodesAreUniqueInTheCompanyAndALocationStaysInItsSite() throws Exception {
    long a = created(SITES, site("S-LA"), editor).get("id").asLong();
    long b = created(SITES, site("S-LB"), editor).get("id").asLong();
    JsonNode loc = created(LOCATIONS, location("L-SAME", a, "STOCK"), editor);

    assertEquals(Map.of("code", "ALREADY_EXISTS"),
        fieldErrors(send("POST", LOCATIONS, location("L-SAME", b, "STOCK"), editor)));
    assertEquals(422, send("PATCH", LOCATIONS + "/" + loc.get("id").asLong(),
        Map.of("version", 0, "siteId", b), editor).statusCode());
    assertEquals(Map.of("siteId", "REQUIRED", "purpose", "REQUIRED"),
        fieldErrors(send("POST", LOCATIONS, Map.of("code", "L-NONE", "name", "Nowhere"), editor)));
    assertEquals(Map.of("siteId", "INVALID_REFERENCE"), fieldErrors(send("POST", LOCATIONS,
        location("L-THEIRS", created(SITES, site("O-LA"), other).get("id").asLong(), "STOCK"), editor)));
  }

  @Test
  void aSitesDefaultLocationCanBeNeitherDisabledNorDeleted() throws Exception {
    long site = created(SITES, site("S-KEEP"), editor).get("id").asLong();
    long main = created(LOCATIONS, location("K-MAIN", site, "STOCK"), editor).get("id").asLong();
    long spare = created(LOCATIONS, location("K-SPARE", site, "STOCK"), editor).get("id").asLong();
    patched(SITES, site, 0, "defaultLocationId", main);

    assertEquals(Map.of("isEnabled", "DEFAULT_LOCATION"), fieldErrors(send("PATCH", LOCATIONS + "/" + main,
        Map.of("version", 0, "isEnabled", false), editor)));
    assertFalse(MySqlTestStack.json(send("GET", LOCATIONS + "/" + main, null, editor))
        .get("_meta").get("can").get("delete").asBoolean());
    assertRejected(409, "RECORD_LOCKED", send("DELETE", LOCATIONS + "/" + main + "?version=0", null, editor));

    // another location is free to go
    patched(LOCATIONS, spare, 0, "isEnabled", false);
    // once the site points elsewhere, so is the old default
    patched(SITES, site, 1, "defaultLocationId", created(LOCATIONS, location("K-NEW", site, "STOCK"), editor)
        .get("id").asLong());
    assertEquals(204, send("DELETE", LOCATIONS + "/" + main + "?version=0", null, editor).statusCode());
  }

  @Test
  void aSitesDefaultLocationCanBeCleared() throws Exception {
    long site = created(SITES, site("S-CLEAR"), editor).get("id").asLong();
    long main = created(LOCATIONS, location("C-MAIN", site, "STOCK"), editor).get("id").asLong();
    patched(SITES, site, 0, "defaultLocationId", main);

    // a null optional id is bound as SQL NULL (it once failed as a 500)
    Map<String, Object> clear = new HashMap<>(Map.of("version", 1));
    clear.put("defaultLocationId", null);
    HttpResponse<String> r = send("PATCH", SITES + "/" + site, clear, editor);
    assertEquals(200, r.statusCode(), r.body());
    assertTrue(MySqlTestStack.json(r).get("defaultLocationId").isNull());
  }

  // ---- permissions and /meta ----

  @Test
  void readersReadAndCannotWrite() throws Exception {
    long site = created(SITES, site("S-RO"), editor).get("id").asLong();
    assertEquals(200, send("GET", SITES + "/" + site, null, reader).statusCode());
    assertEquals(403, send("POST", SITES, site("S-RO2"), reader).statusCode());
    assertEquals(403, send("POST", LOCATIONS, location("RO-STOCK", site, "STOCK"), reader).statusCode());
    assertRejected(404, "NOT_FOUND", send("GET", SITES + "/" + site, null, other));
  }

  @Test
  void metaDescribesSitesAndLocations() throws Exception {
    HttpResponse<String> r = send("GET", "/meta", null, editor);
    assertEquals(200, r.statusCode(), r.body());
    String body = r.body();
    assertTrue(body.contains("/inventory/sites"), body);
    assertTrue(body.contains("/inventory/locations"), body);
  }
}
