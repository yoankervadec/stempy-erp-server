package com.lesconstructionssapete.stempyerpserver.modules.staff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;

/**
 * Employees (docs/ARCHITECTURE.md §37) against MySQL: the document and its
 * stores, the store rules, the staff ID and the user account each once in a
 * company, the PIN actions, and the permissions. Commission plans and
 * employees as sales staff are SalesCommissionsMySqlTest's; POS roles and the
 * PIN check PosRolesMySqlTest's.
 */
class EmployeesMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PATH = StaffModule.EMPLOYEES_PATH;
  private static final long ACME = 2, OTHER = 3;
  private static final long U1 = 2, U2 = 3, U3 = 4;

  private static MySqlTestStack stack;
  private static String admin; // U1: ADMINISTRATOR in ACME and OTHER
  private static String reader; // U2: staff.employee.read only
  private static String clerk; // U3: no staff permission
  private static long store, store2, warehouse, otherStore;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(EmployeesMySqlTest.class, AuthSettings.defaults(), EmployeesMySqlTest::seed);
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    clerk = stack.login("U3", PASSWORD);
    store = stack.idOf("sites", ACME, "STORE");
    store2 = stack.idOf("sites", ACME, "STORE2");
    warehouse = stack.idOf("sites", ACME, "WH");
    otherStore = stack.idOf("sites", OTHER, "STORE");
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
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Reader", ACME).user(U3, "U3", "Clerk", ACME);
    seed.member(U1, ACME).member(U1, OTHER).member(U2, ACME).member(U3, ACME);
    seed.role(ACME, 11, "STAFF_READER", List.of("staff.employee.read"));
    seed.role(ACME, 12, "CLERK", List.of("masterdata.product.read"));
    seed.administrator(U1, ACME).administrator(U1, OTHER).assign(U2, ACME, 11).assign(U3, ACME, 12);
    seed.store(ACME);
    seed.store(OTHER);
    seed.insert("sites", "company_id", ACME, "code", "STORE2", "name", "Second store", "kind", "STORE",
        "country_code", "CA");
    seed.insert("sites", "company_id", ACME, "code", "WH", "name", "Warehouse", "kind", "WAREHOUSE",
        "country_code", "CA");
  }

  // ---- tests ----

  @Test
  void anEmployeeHasAHomeStoreAndOtherStores() throws Exception {
    JsonNode created = ok(201, send("POST", PATH, """
        {"employeeNo": "E-100", "name": "Alice", "userId": %d, "homeSiteId": %d,
         "stores": [{"siteId": %d}]}""".formatted(U2, store, store2), admin));
    assertEquals("E-100", created.get("employeeNo").asText());
    assertEquals(U2, created.get("userId").asLong());
    assertEquals(store, created.get("homeSiteId").asLong());
    assertEquals(1, created.get("stores").size());
    assertEquals(store2, created.get("stores").get(0).get("siteId").asLong());
    assertEquals(true, created.get("isEnabled").asBoolean());

    long id = created.get("id").asLong();
    JsonNode renamed = ok(200, send("PATCH", PATH + "/" + id, """
        {"version": %d, "name": "Alice B.", "stores": []}""".formatted(created.get("version").asLong()), admin));
    assertEquals("Alice B.", renamed.get("name").asText());
    assertEquals(0, renamed.get("stores").size());
    // the staff ID is set once
    assertEquals(List.of("employeeNo:READ_ONLY"), errors(send("PATCH", PATH + "/" + id, """
        {"version": %d, "employeeNo": "E-101"}""".formatted(renamed.get("version").asLong()), admin)));
  }

  @Test
  void storesAreStoreSitesListedOnceBesidesTheHomeOne() throws Exception {
    assertEquals(List.of("homeSiteId:REQUIRED"), errors(send("POST", PATH,
        "{\"employeeNo\": \"E-200\", \"name\": \"No store\"}", admin)));
    assertEquals(List.of("homeSiteId:NOT_A_STORE"), errors(send("POST", PATH, """
        {"employeeNo": "E-201", "name": "Warehouse", "homeSiteId": %d}""".formatted(warehouse), admin)));
    assertEquals(List.of("stores[0].siteId:NOT_A_STORE"), errors(send("POST", PATH, """
        {"employeeNo": "E-202", "name": "Also the warehouse", "homeSiteId": %d, "stores": [{"siteId": %d}]}"""
        .formatted(store, warehouse), admin)));
    assertEquals(List.of("stores[1].siteId:DUPLICATE_STORE"), errors(send("POST", PATH, """
        {"employeeNo": "E-203", "name": "Twice", "homeSiteId": %d, "stores": [{"siteId": %d}, {"siteId": %d}]}"""
        .formatted(store, store2, store2), admin)));
    assertEquals(List.of("stores[0].siteId:HOME_STORE_LISTED"), errors(send("POST", PATH, """
        {"employeeNo": "E-204", "name": "Home again", "homeSiteId": %d, "stores": [{"siteId": %d}]}"""
        .formatted(store, store), admin)));
    // another company's store is no reference here
    assertEquals(List.of("homeSiteId:INVALID_REFERENCE"), errors(send("POST", PATH, """
        {"employeeNo": "E-205", "name": "Elsewhere", "homeSiteId": %d}""".formatted(otherStore), admin)));
  }

  @Test
  void theStaffIdAndTheUserAccountAreEachOnceInACompany() throws Exception {
    ok(201, send("POST", PATH, """
        {"employeeNo": "E-300", "name": "Bob", "userId": %d, "homeSiteId": %d}""".formatted(U3, store), admin));
    assertEquals(List.of("employeeNo:ALREADY_EXISTS"), errors(send("POST", PATH, """
        {"employeeNo": "E-300", "name": "Bob again", "homeSiteId": %d}""".formatted(store), admin)));
    assertEquals(List.of("userId:ALREADY_EXISTS"), errors(send("POST", PATH, """
        {"employeeNo": "E-301", "name": "Bob's account again", "userId": %d, "homeSiteId": %d}"""
        .formatted(U3, store), admin)));
    assertEquals(List.of("employeeNo:INVALID_FORMAT"), errors(send("POST", PATH, """
        {"employeeNo": "e 302", "name": "Lower case", "homeSiteId": %d}""".formatted(store), admin)));
    // the same staff ID and user in another company: another employee
    ok(201, send("POST", PATH, """
        {"employeeNo": "E-300", "name": "Bob at OTHER", "userId": %d, "homeSiteId": %d}"""
        .formatted(U3, otherStore), admin, OTHER));
  }

  @Test
  void employeesNeedTheStaffPermissions() throws Exception {
    long id = ok(201, send("POST", PATH, """
        {"employeeNo": "E-400", "name": "Carol", "homeSiteId": %d}""".formatted(store), admin)).get("id").asLong();
    ok(200, send("GET", PATH + "/" + id, null, reader));
    assertEquals(403, send("POST", PATH, """
        {"employeeNo": "E-401", "name": "By a reader", "homeSiteId": %d}""".formatted(store), reader).statusCode());
    assertEquals(403, send("GET", PATH + "/" + id, null, clerk).statusCode());
    assertEquals(403, send("GET", StaffModule.COMMISSION_PLANS_PATH + "/1", null, reader).statusCode());
  }

  @Test
  void aManagerSetsAndClearsAPinThatNeverLeavesTheServer() throws Exception {
    JsonNode created = ok(201, send("POST", PATH, """
        {"employeeNo": "E-500", "name": "Dave", "homeSiteId": %d}""".formatted(store), admin));
    long id = created.get("id").asLong();
    assertTrue(created.get("pinSetAt").isNull());
    String pin = PATH + "/" + id + "/pin";

    assertEquals(List.of("pin:REQUIRED"), errors(send("POST", pin, "{}", admin)));
    for (String bad : List.of("\"123\"", "\"123456789\"", "\"12a4\"", "1234", "\" 1234\"")) {
      assertEquals(List.of("pin:INVALID_PIN"), errors(send("POST", pin, "{\"pin\": " + bad + "}", admin)), bad);
    }
    assertEquals(List.of("other:UNKNOWN_FIELD"),
        errors(send("POST", pin, "{\"pin\": \"1234\", \"other\": 1}", admin)));
    assertEquals(403, send("POST", pin, "{\"pin\": \"1234\"}", reader).statusCode());

    HttpResponse<String> set = send("POST", pin, "{\"pin\": \"482913\"}", admin);
    JsonNode withPin = ok(200, set);
    assertEquals("no-store", set.headers().firstValue("Cache-Control").orElse(""));
    assertFalse(withPin.get("pinSetAt").isNull());
    assertEquals(created.get("version").asLong() + 1, withPin.get("version").asLong());
    assertFalse(set.body().contains("482913") || set.body().toLowerCase().contains("hash"), set.body());
    String hash = pinHash(id);
    assertFalse(hash == null || hash.contains("482913"));

    JsonNode history = ok(200, send("GET", PATH + "/" + id + "/history", null, admin)).get("data");
    assertEquals("PIN_SET", history.get(0).get("action").asText());
    assertEquals(List.of("pinSetAt"), fieldNames(history.get(0).get("changes")));
    assertFalse(history.toString().contains("482913") || history.toString().contains(hash));

    JsonNode cleared = ok(200, send("POST", PATH + "/" + id + "/clear-pin", null, admin));
    assertTrue(cleared.get("pinSetAt").isNull());
    assertNull(pinHash(id));
    assertEquals("PIN_CLEARED",
        ok(200, send("GET", PATH + "/" + id + "/history", null, admin)).get("data").get(0).get("action").asText());
    HttpResponse<String> again = send("POST", PATH + "/" + id + "/clear-pin", null, admin);
    assertEquals(409, again.statusCode(), again.body());
    assertEquals("NO_PIN", MySqlTestStack.json(again).get("code").asText());

    // the generic writes can't touch it
    assertEquals(List.of("pinSetAt:READ_ONLY"), errors(send("PATCH", PATH + "/" + id, """
        {"version": %d, "pinSetAt": "2026-01-01T00:00:00Z"}""".formatted(cleared.get("version").asLong()), admin)));
    assertEquals(404, send("POST", PATH + "/999999/pin", "{\"pin\": \"1234\"}", admin).statusCode());
  }

  // ---- helpers ----

  private static String pinHash(long id) throws SQLException {
    try (var c = stack.dataSource().getConnection();
        var ps = c.prepareStatement("SELECT pin_hash FROM employees WHERE id = ?")) {
      ps.setLong(1, id);
      try (var rs = ps.executeQuery()) {
        rs.next();
        return rs.getString(1);
      }
    }
  }

  private static List<String> fieldNames(JsonNode object) {
    List<String> out = new ArrayList<>();
    object.fieldNames().forEachRemaining(out::add);
    return out;
  }

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token);
  }

  private static HttpResponse<String> send(String method, String path, String body, String token, long company)
      throws Exception {
    return stack.send(method, path, body, token, company);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  /** A 422's errors as "field:CODE". */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out;
  }
}
