package com.lesconstructionssapete.stempyerpserver.modules.masterdata.reference;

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
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;

/**
 * Currencies and units of measure (docs/ARCHITECTURE.md §24): install-wide
 * master data on the generic routes. One list for every company, codes
 * validated, a currency's code fixed once created, no delete.
 *
 * Tests that change rows create their own, so they don't depend on order.
 */
class ReferenceDataRoutesMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String CURRENCIES = "/masterdata/currencies";
  private static final String UNITS = "/masterdata/units-of-measure";

  private static MySqlTestStack stack;
  private static String editor; // U1: every currency / unit permission in ACME
  private static String reader; // U2: read only, ACME
  private static String other; // U3: every currency / unit permission in OTHER

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(ReferenceDataRoutesMySqlTest.class, AuthSettings.defaults(),
        ReferenceDataRoutesMySqlTest::seed);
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

  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2, OTHER = 3;
  private static final long U1 = 2, U2 = 3, U3 = 4;

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME").company(OTHER, "OTHER");
    // created by SYSTEM, as rows the server seeds
    seed.user(U1, "U1", "Editor", ACME).user(U2, "U2", "Reader", ACME).user(U3, "U3", "Other editor", OTHER);
    seed.member(U1, ACME).member(U2, ACME).member(U3, OTHER);
    seed.role(ACME, 10, "EDITOR", List.of("masterdata.currency.read", "masterdata.currency.create",
        "masterdata.currency.update", "masterdata.unitOfMeasure.read", "masterdata.unitOfMeasure.create",
        "masterdata.unitOfMeasure.update"));
    seed.role(OTHER, 110, "EDITOR", List.of("masterdata.currency.read", "masterdata.currency.create",
        "masterdata.currency.update", "masterdata.unitOfMeasure.read", "masterdata.unitOfMeasure.create",
        "masterdata.unitOfMeasure.update"));
    seed.role(ACME, 11, "READER", List.of("masterdata.currency.read", "masterdata.unitOfMeasure.read"));
    seed.assign(U1, ACME, 10).assign(U2, ACME, 11).assign(U3, OTHER, 110);
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
    return stack.send(method, path, body == null ? null : JsonMapperFactory.newObjectMapper().writeValueAsString(body),
        token);
  }

  private static JsonNode created(String path, Map<String, Object> body, String token) throws Exception {
    HttpResponse<String> r = send("POST", path, body, token);
    assertEquals(201, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static Map<String, String> fieldErrors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    Map<String, String> out = new HashMap<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.put(e.get("field").asText(), e.get("code").asText()));
    return out;
  }

  private static List<String> codes(String path, String token) throws Exception {
    HttpResponse<String> r = stack.send("QUERY", path, "{\"limit\":100}", token);
    assertEquals(200, r.statusCode(), r.body());
    List<String> out = new java.util.ArrayList<>();
    MySqlTestStack.json(r).get("data").forEach(row -> out.add(row.get("code").asText()));
    return out;
  }

  // ---- currencies ----

  @Test
  void aCurrencyIsTheCompanysOwn() throws Exception {
    JsonNode row = created(CURRENCIES, Map.of("code", "USD", "name", "US dollar"), editor);

    assertEquals("USD", row.get("code").asText());
    assertEquals("US dollar", row.get("name").asText());
    assertTrue(row.get("isEnabled").asBoolean());
    assertEquals(U1, row.get("createdBy").asLong());
    assertFalse(row.has("companyId"));
    assertEquals(Map.of("code", "ALREADY_EXISTS"), // once per company
        fieldErrors(send("POST", CURRENCIES, Map.of("code", "USD", "name", "Again"), editor)));
    assertFalse(codes(CURRENCIES, other).contains("USD")); // the other company doesn't see it
    created(CURRENCIES, Map.of("code", "USD", "name", "Dollar US"), other); // and has its own
    assertEquals(404, send("PATCH", CURRENCIES + "/" + row.get("id").asLong(), Map.of("version", 0, "name", "x"),
        other).statusCode());
  }

  @Test
  void aCurrencyCodeMustBeAnIso4217CodeWithAMinorUnit() throws Exception {
    for (String bad : List.of("usd", "ZZZ", "XAU", "CA", "")) {
      Map<String, String> errors = fieldErrors(send("POST", CURRENCIES, Map.of("code", bad, "name", "Bad"), editor));
      assertTrue(Map.of("code", "INVALID_FORMAT").equals(errors) || Map.of("code", "REQUIRED").equals(errors),
          bad + ": " + errors);
    }
    assertEquals(Map.of("name", "REQUIRED"), fieldErrors(send("POST", CURRENCIES, Map.of("code", "EUR"), editor)));
  }

  @Test
  void aCurrencyKeepsItsCodeButItsNameAndStateChange() throws Exception {
    JsonNode row = created(CURRENCIES, Map.of("code", "GBP", "name", "Pound"), editor);
    String path = CURRENCIES + "/" + row.get("id").asLong();

    HttpResponse<String> r = send("PATCH", path, Map.of("version", 0, "name", "Pound sterling", "isEnabled", false),
        editor);
    assertEquals(200, r.statusCode(), r.body());
    assertEquals("Pound sterling", MySqlTestStack.json(r).get("name").asText());
    assertFalse(MySqlTestStack.json(r).get("isEnabled").asBoolean());

    r = send("PATCH", path, Map.of("version", 1, "code", "JPY"), editor);
    assertEquals(422, r.statusCode(), r.body());
    assertEquals("GBP", MySqlTestStack.json(send("GET", path, null, editor)).get("code").asText());
  }

  @Test
  void aCurrencySeededBySystemCanBeRenamed() throws Exception {
    // the base currency row company setup created, acting as SYSTEM
    String path = CURRENCIES + "/" + stack.idOf("currencies", ACME, "CAD");
    HttpResponse<String> r = send("GET", path, null, reader);
    assertEquals(200, r.statusCode(), r.body());
    assertEquals(SystemActor.USER_ID, MySqlTestStack.json(r).get("createdBy").asLong());

    r = send("PATCH", path, Map.of("version", 0, "name", "Canadian dollar"), editor);
    assertEquals(200, r.statusCode(), r.body());
    assertEquals(U1, MySqlTestStack.json(r).get("updatedBy").asLong());
  }

  // ---- units of measure ----

  @Test
  void aUnitIsTheCompanysOwnAndItsCodeCanBeCorrected() throws Exception {
    JsonNode row = created(UNITS, Map.of("code", "BXO", "description", "Box"), editor);
    assertFalse(codes(UNITS, other).contains("BXO"));
    assertEquals(404, send("PATCH", UNITS + "/" + row.get("id").asLong(), Map.of("version", 0, "code", "BOX"),
        other).statusCode());

    HttpResponse<String> r = send("PATCH", UNITS + "/" + row.get("id").asLong(), Map.of("version", 0, "code", "BOX"),
        editor);
    assertEquals(200, r.statusCode(), r.body());
    assertEquals("BOX", MySqlTestStack.json(r).get("code").asText());
  }

  @Test
  void aUnitCodeIsShortUpperCase() throws Exception {
    assertEquals(Map.of("code", "INVALID_FORMAT"),
        fieldErrors(send("POST", UNITS, Map.of("code", "kg", "description", "Kilogram"), editor)));
    assertEquals(Map.of("code", "INVALID_FORMAT"),
        fieldErrors(send("POST", UNITS, Map.of("code", "1KG", "description", "Kilogram"), editor)));
    assertEquals(Map.of("description", "REQUIRED"), fieldErrors(send("POST", UNITS, Map.of("code", "BX"), editor)));
    assertEquals(Map.of("code", "ALREADY_EXISTS"),
        fieldErrors(send("POST", UNITS, Map.of("code", "UN", "description", "Unit"), editor)));
  }

  // ---- both ----

  @Test
  void neitherCanBeDeleted() throws Exception {
    assertEquals(404, send("DELETE", CURRENCIES + "/" + stack.idOf("currencies", ACME, "CAD") + "?version=0", null,
        editor).statusCode());
    assertEquals(404, send("DELETE", UNITS + "/" + stack.idOf("units_of_measure", ACME, "UN") + "?version=0", null,
        editor).statusCode());
  }

  @Test
  void readersCanOnlyRead() throws Exception {
    assertTrue(codes(CURRENCIES, reader).contains("CAD"));
    assertTrue(codes(UNITS, reader).contains("UN"));
    assertEquals(403, send("POST", CURRENCIES, Map.of("code", "CHF", "name", "Franc"), reader).statusCode());
    assertEquals(403, send("POST", UNITS, Map.of("code", "M", "description", "Metre"), reader).statusCode());
  }
}
