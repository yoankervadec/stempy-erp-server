package com.lesconstructionssapete.stempyerpserver.modules.staff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.PosEmployee;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.error.RateLimitedException;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;

/**
 * POS roles and the pos.* split (docs/ARCHITECTURE.md §37.2) against MySQL:
 * POS roles give POS permissions only, user roles and overrides never do, and
 * StaffApi.checkPin signs an employee in with what their POS role gives. No
 * module declares a POS permission yet: a test module declares two.
 */
class PosRolesMySqlTest {

  static final String SELL = "pos.test.sell";
  static final String REFUND = "pos.test.refund";

  /** Stands in for the POS module until it declares its own. */
  static final class PosPermissionsModule implements ERPModule {
    @Override
    public String name() {
      return "test-pos-permissions";
    }

    @Override
    public void registerPermissions(PermissionRegistry permissions) {
      permissions.declare(SELL, "Sell").declare(REFUND, "Refund");
    }

    @Override
    public void registerEntities(EntityRegistry entityRegistry) {
    }
  }

  private static final String PASSWORD = "test-password";
  private static final String ROLES = StaffModule.POS_ROLES_PATH;
  private static final String EMPLOYEES = StaffModule.EMPLOYEES_PATH;
  private static final long ACME = 2;
  private static final long U1 = 2, U2 = 3, U3 = 4;

  private static MySqlTestStack stack;
  private static StaffApi staff;
  private static String admin; // U1: ADMINISTRATOR (allPermissions)
  private static String reader; // U2: staff.posRole.read only
  private static long store, store2, store3;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosRolesMySqlTest.class, AuthSettings.defaults(), PosRolesMySqlTest::seed,
        List.of(new PosPermissionsModule()));
    for (String u : List.of("U1", "U2")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    staff = stack.services().get(StaffApi.class);
    store = stack.idOf("sites", ACME, "STORE");
    store2 = stack.idOf("sites", ACME, "STORE2");
    store3 = stack.idOf("sites", ACME, "STORE3");
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME");
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Reader", ACME).user(U3, "U3", "Clerk", ACME);
    seed.member(U1, ACME).member(U2, ACME).member(U3, ACME);
    seed.role(ACME, 11, "POS_ROLE_READER", List.of("staff.posRole.read"));
    seed.administrator(U1, ACME).assign(U2, ACME, 11);
    seed.store(ACME);
    for (String code : List.of("STORE2", "STORE3")) {
      seed.insert("sites", "company_id", ACME, "code", code, "name", code, "kind", "STORE", "country_code", "CA");
    }
  }

  // ---- POS roles ----

  @Test
  void aPosRoleGivesPosPermissionsOnly() throws Exception {
    JsonNode created = ok(201, send("POST", ROLES, """
        {"code": "CASHIER", "name": "Cashier", "permissions": ["%s"]}""".formatted(SELL), admin));
    long id = created.get("id").asLong();
    assertFalse(created.get("allPermissions").asBoolean());
    JsonNode given = ok(200, send("GET", ROLES + "/" + id + "/permissions", null, reader));
    assertEquals(List.of(SELL), names(given.get("permissions")));

    assertEquals(List.of("permissions:NOT_A_POS_PERMISSION"), errors(send("POST", ROLES, """
        {"code": "CLERK", "name": "Clerk", "permissions": ["staff.employee.read"]}""", admin)));
    assertEquals(List.of("permissions:UNKNOWN_PERMISSION"), errors(send("POST", ROLES, """
        {"code": "CLERK", "name": "Clerk", "permissions": ["pos.test.nothing"]}""", admin)));
    assertEquals(List.of("code:ALREADY_EXISTS"), errors(send("POST", ROLES, """
        {"code": "CASHIER", "name": "Again"}""", admin)));
    assertEquals(List.of("code:INVALID_FORMAT"), errors(send("POST", ROLES, """
        {"code": "cashier 2", "name": "Lower case"}""", admin)));

    JsonNode changed = ok(200, send("PATCH", ROLES + "/" + id, """
        {"version": %d, "permissions": ["%s", "%s"]}""".formatted(created.get("version").asLong(), SELL, REFUND),
        admin));
    assertEquals(List.of(REFUND, SELL),
        names(ok(200, send("GET", ROLES + "/" + id + "/permissions", null, admin)).get("permissions")));
    assertEquals(List.of("code:READ_ONLY"), errors(send("PATCH", ROLES + "/" + id, """
        {"version": %d, "code": "OTHER"}""".formatted(changed.get("version").asLong()), admin)));
    assertEquals(409, send("PATCH", ROLES + "/" + id, """
        {"version": 0, "name": "Stale"}""", admin).statusCode());
    JsonNode history = ok(200, send("GET", ROLES + "/" + id + "/history", null, admin)).get("data");
    assertTrue(history.get(0).get("changes").has("permissions"), history.toString());

    // what a POS role can name: the pos module's and this test's
    assertEquals(List.of("pos.account.overLimit", "pos.cash.drop", "pos.cash.noSale", "pos.cash.paidIn", "pos.cash.paidOut", "pos.cheque.overLimit",
        "pos.customerOrder.cancel", "pos.customerOrder.depositOverride",
        "pos.price.adjust", "pos.price.historical", "pos.receipt.reprint", "pos.refund.otherTender", "pos.report.read", "pos.return.late", "pos.return.make",
        "pos.return.noReceipt", "pos.sale.make", "pos.session.close", "pos.session.open", REFUND, SELL,
        "pos.transaction.postVoid", "pos.transaction.void"), names(ok(200, send("GET", StaffModule.POS_PERMISSIONS_PATH, null,
        reader)).get("data")));
    // reading isn't changing
    assertEquals(403, send("POST", ROLES, "{\"code\": \"X\", \"name\": \"X\"}", reader).statusCode());
  }

  @Test
  void userRolesAndOverridesNeverGivePosPermissions() throws Exception {
    assertEquals(List.of("permissions:NOT_A_BACK_OFFICE_PERMISSION"), errors(send("POST", "/access/roles", """
        {"code": "TILL", "name": "Till", "permissions": ["%s"]}""".formatted(SELL), admin)));
    assertEquals(List.of("overrides:NOT_A_BACK_OFFICE_PERMISSION"), errors(send("PUT", "/access/members/" + U3,
        """
        {"overrides": {"%s": "GRANT"}}""".formatted(SELL), admin)));
    // an allPermissions user role holds every back-office permission, and no POS one
    List<String> held = names(ok(200, send("GET", "/access/members/" + U1, null, admin)).get("permissions"));
    assertTrue(held.contains(PosRoleService.MANAGE), held.toString());
    assertFalse(held.contains(SELL) || held.contains(REFUND), held.toString());
    // nor are they in the user role editor's list
    List<String> catalogue = names(ok(200, send("GET", "/access/permissions", null, admin)).get("data"));
    assertTrue(catalogue.contains(PosRoleService.MANAGE));
    assertFalse(catalogue.contains(SELL), catalogue.toString());
  }

  // ---- employees and the PIN check ----

  @Test
  void aDisabledPosRoleIsRefusedWhenNewlyNamed() throws Exception {
    long off = role("OFF_ROLE", "\"isEnabled\": false, \"permissions\": [\"" + SELL + "\"]");
    assertEquals(List.of("posRoleId:DISABLED"), errors(send("POST", EMPLOYEES, """
        {"employeeNo": "D-1", "name": "Dana", "homeSiteId": %d, "posRoleId": %d}""".formatted(store, off), admin)));
  }

  @Test
  void anEmployeeSignsInWithTheirPinAtTheirStores() throws Exception {
    long cashier = role("TILL_CASHIER", "\"permissions\": [\"" + SELL + "\"]");
    long id = employee("P-1", cashier, "1234", store2, store3);
    disableStoreLine(id, store3);

    PosEmployee signedIn = check("P-1", "1234", store).orElseThrow();
    assertEquals(id, signedIn.id());
    assertEquals("P-1", signedIn.employeeNo());
    assertEquals(Set.of(SELL), signedIn.permissions());
    assertEquals("TILL_CASHIER", signedIn.posRole().code());
    assertTrue(check("p-1 ", "1234", store2).isPresent(), "a listed store; the staff ID case aside");
    assertFalse(check("P-1", "1234", store3).isPresent(), "a disabled line is no store of theirs");
    assertFalse(check("P-1", "4321", store).isPresent(), "a wrong PIN");
    assertFalse(check("NOPE", "1234", store).isPresent(), "no such employee");
    assertTrue(check("P-1", "1234", store).isPresent());

    // the role decides what they hold, now
    JsonNode role = ok(200, send("GET", ROLES + "/" + cashier, null, admin));
    role = ok(200, send("PATCH", ROLES + "/" + cashier, "{\"version\": %d, \"isEnabled\": false}"
        .formatted(role.get("version").asLong()), admin));
    assertFalse(check("P-1", "1234", store).isPresent(), "a disabled POS role: no POS");
    assertEquals(Set.of(), posPermissions(id));
    ok(200, send("PATCH", ROLES + "/" + cashier, "{\"version\": %d, \"isEnabled\": true, \"allPermissions\": true}"
        .formatted(role.get("version").asLong()), admin));
    Set<String> all = Set.of("pos.account.overLimit", "pos.cash.drop", "pos.cash.noSale", "pos.cash.paidIn", "pos.cash.paidOut", "pos.cheque.overLimit",
        "pos.customerOrder.cancel", "pos.customerOrder.depositOverride",
        "pos.price.adjust", "pos.price.historical", "pos.receipt.reprint", "pos.refund.otherTender", "pos.report.read", "pos.return.late", "pos.return.make",
        "pos.return.noReceipt", "pos.sale.make", "pos.session.close", "pos.session.open", SELL, REFUND,
        "pos.transaction.postVoid", "pos.transaction.void");
    // every POS permission declared
    assertEquals(all, check("P-1", "1234", store).orElseThrow().permissions());
    assertEquals(all, posPermissions(id));
    assertEquals(Set.of(), posPermissions(id, store3), "not at a store that isn't theirs");

    JsonNode employee = ok(200, send("GET", EMPLOYEES + "/" + id, null, admin));
    ok(200, send("PATCH", EMPLOYEES + "/" + id, "{\"version\": %d, \"isEnabled\": false}"
        .formatted(employee.get("version").asLong()), admin));
    assertFalse(check("P-1", "1234", store).isPresent(), "a disabled employee");
    assertEquals(Set.of(), posPermissions(id));
  }

  @Test
  void withoutAPinOrAPosRoleThereIsNoPos() throws Exception {
    long cashier = role("NO_PIN_CASHIER", "\"permissions\": [\"" + SELL + "\"]");
    employee("P-2", cashier, null);
    assertFalse(check("P-2", "1234", store).isPresent(), "no PIN");
    employee("P-3", null, "1234");
    assertFalse(check("P-3", "1234", store).isPresent(), "no POS role");
  }

  @Test
  void pinChecksAreThrottledPerStaffId() throws Exception {
    long cashier = role("THROTTLED", "\"permissions\": [\"" + SELL + "\"]");
    employee("P-4", cashier, "1234");
    for (int i = 0; i < AuthSettings.defaults().maxFailedLogins(); i++) {
      assertFalse(check("P-4", "0000", store).isPresent());
    }
    RateLimitedException e = assertThrows(RateLimitedException.class, () -> check("P-4", "1234", store));
    assertEquals("LOGIN_RATE_LIMITED", e.code());
    employee("P-5", cashier, "1234");
    assertTrue(check("P-5", "1234", store).isPresent(), "another staff ID is not held back");
  }

  @Test
  void aRightPinWithoutThePermissionStillCountsAsAFailure() throws Exception {
    long refunds = role("REFUNDS_ONLY", "\"permissions\": [\"" + REFUND + "\"]");
    employee("P-6", refunds, "1234");
    int max = AuthSettings.defaults().maxFailedLogins();
    for (int i = 0; i < max - 1; i++) {
      assertFalse(check("P-6", "0000", store).isPresent());
    }
    assertFalse(check("P-6", "1234", store).isPresent(), "the right PIN, but the role doesn't give " + SELL);
    assertThrows(RateLimitedException.class, () -> check("P-6", "1234", store),
        "the right PIN didn't clear the count: the throttle doesn't tell it apart");
  }

  // ---- helpers ----

  private static long role(String code, String more) throws Exception {
    return ok(201, send("POST", ROLES, "{\"code\": \"%s\", \"name\": \"%s\", %s}".formatted(code, code, more),
        admin)).get("id").asLong();
  }

  /** An employee at the home store, with these other stores; posRoleId and pin null: none. */
  private static long employee(String no, Long posRoleId, String pin, long... stores) throws Exception {
    StringBuilder lines = new StringBuilder();
    for (long s : stores) {
      lines.append(lines.isEmpty() ? "" : ", ").append("{\"siteId\": ").append(s).append('}');
    }
    long id = ok(201, send("POST", EMPLOYEES, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %s, "stores": [%s]}"""
        .formatted(no, no, store, posRoleId, lines), admin)).get("id").asLong();
    if (pin != null) {
      ok(200, send("POST", EMPLOYEES + "/" + id + "/pin", "{\"pin\": \"" + pin + "\"}", admin));
    }
    return id;
  }

  private static void disableStoreLine(long employeeId, long siteId) throws SQLException {
    try (var c = stack.dataSource().getConnection();
        var ps = c.prepareStatement("UPDATE employee_sites SET is_enabled = FALSE WHERE employee_id = ? AND site_id = ?")) {
      ps.setLong(1, employeeId);
      ps.setLong(2, siteId);
      assertEquals(1, ps.executeUpdate());
      if (!c.getAutoCommit()) {
        c.commit();
      }
    }
  }

  private static Optional<PosEmployee> check(String employeeNo, String pin, long siteId) {
    return stack.uowFactory().execute(uow -> staff.checkPin(uow, ACME, employeeNo, pin.toCharArray(), siteId, SELL));
  }

  /** At their home store. */
  private static Set<String> posPermissions(long employeeId) {
    return posPermissions(employeeId, store);
  }

  private static Set<String> posPermissions(long employeeId, long siteId) {
    return stack.uowFactory().executeReadOnly(uow -> staff.posPermissions(uow, ACME, employeeId, siteId));
  }

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  /** Names from a list of permission objects ({name, ...}) or strings. */
  private static List<String> names(JsonNode list) {
    List<String> out = new ArrayList<>();
    list.forEach(n -> out.add(n.isTextual() ? n.asText() : n.get("name").asText()));
    return out;
  }

  /** A 422's errors as "field:CODE". */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out;
  }
}
