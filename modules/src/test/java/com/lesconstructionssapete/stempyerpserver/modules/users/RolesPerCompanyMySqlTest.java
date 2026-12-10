package com.lesconstructionssapete.stempyerpserver.modules.users;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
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
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditRecord;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * Roles are each company's own (docs/FOUNDATION.md F7b): a company sees and
 * gives only its own, the database refuses a role of another company, and
 * the cross-company actions give one user the same role code in several
 * companies at once.
 */
class RolesPerCompanyMySqlTest {

  private static final String PASSWORD = "correct horse battery";
  private static final String PRODUCT_READ = "masterdata.product.read";
  private static final String CATEGORY_READ = "masterdata.productCategory.read";
  private static final List<String> ACCESS = List.of("users.access.read", "users.access.manage", "users.role.read",
      "users.role.manage", "users.user.read", PRODUCT_READ);

  private static MySqlTestStack stack;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(RolesPerCompanyMySqlTest.class, AuthSettings.defaults(),
        RolesPerCompanyMySqlTest::seed);
    for (String userNo : List.of("ROOT", "BOTH", "ONLY", "TARGET")) {
      stack.users().setPassword(userNo, PASSWORD.toCharArray());
    }
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  /**
   * <pre>
   * user     SYSTEM          ACME                        BETA                GAMMA
   * ROOT     ADMINISTRATOR
   * BOTH                     ACCESS                      ACCESS
   * ONLY                     ACCESS
   * TARGET                   READER + GRANT categories
   * GRANTED                  READER + GRANT categories   (only for the CANNOT_GRANT copy)
   * WIPE                     READER                      CATALOG
   *
   * roles    ADMINISTRATOR   ADMINISTRATOR, ACCESS,      ADMINISTRATOR,      ADMINISTRATOR,
   *          (V2, id 1)      READER, CATALOG             ACCESS, READER,     READER
   *                                                      CATALOG, BETA_ONLY
   * </pre>
   *
   * ACCESS manages access with nothing but product reading; CATALOG reads
   * products and categories.
   */
  private static final long ACME = 2, BETA = 3, GAMMA = 4;
  private static final long ROOT = 2, BOTH = 3, ONLY = 4, TARGET = 5, NEWBIE = 6, WIPE = 7, GRANTED = 8;

  private static void seed(Statement st) throws SQLException {
    TestSeed seed = TestSeed.on(st);
    seed.company(ACME, "ACME").company(BETA, "BETA").company(GAMMA, "GAMMA");
    seed.user(ROOT, "ROOT", "Root", SystemActor.COMPANY_ID).user(BOTH, "BOTH", "Both", ACME)
        .user(ONLY, "ONLY", "Only", ACME).user(TARGET, "TARGET", "Target", ACME).user(NEWBIE, "NEWBIE", "New", null)
        .user(WIPE, "WIPE", "Wipe", ACME).user(GRANTED, "GRANTED", "Granted", ACME);
    seed.member(ROOT, SystemActor.COMPANY_ID).member(BOTH, ACME).member(BOTH, BETA).member(ONLY, ACME)
        .member(TARGET, ACME).member(WIPE, ACME).member(WIPE, BETA).member(GRANTED, ACME);
    seed.role(ACME, 10, "ACCESS", ACCESS).role(ACME, 11, "READER", List.of(PRODUCT_READ))
        .role(ACME, 12, "CATALOG", List.of(PRODUCT_READ, CATEGORY_READ));
    seed.role(BETA, 20, "ACCESS", ACCESS).role(BETA, 21, "READER", List.of(PRODUCT_READ))
        .role(BETA, 22, "CATALOG", List.of(PRODUCT_READ, CATEGORY_READ)).role(BETA, 23, "BETA_ONLY", List.of());
    seed.role(GAMMA, 31, "READER", List.of(PRODUCT_READ));
    // SYSTEM's ADMINISTRATOR is the one the V2 migration seeds, id 1
    seed.assign(ROOT, SystemActor.COMPANY_ID, 1).assign(BOTH, ACME, 10).assign(BOTH, BETA, 20)
        .assign(ONLY, ACME, 10).assign(TARGET, ACME, 11).assign(WIPE, ACME, 11).assign(WIPE, BETA, 22).assign(GRANTED, ACME, 11);
    seed.override(TARGET, ACME, CATEGORY_READ, "GRANT").override(GRANTED, ACME, CATEGORY_READ, "GRANT");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body, String token, long company)
      throws Exception {
    return stack.send(method, path, body, token, company);
  }

  private static JsonNode expect(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return r.body().isEmpty() ? null : MySqlTestStack.json(r);
  }

  private static JsonNode assertRejected(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    JsonNode body = MySqlTestStack.json(r);
    assertEquals(code, body.has("code") && !body.get("code").asText().equals("VALIDATION_FAILED")
        ? body.get("code").asText() : body.get("errors").get(0).get("code").asText(), r.body());
    return body;
  }

  /** The user's role codes in the company, by code, straight from the tables. */
  private static List<String> roles(long userId, long company) throws SQLException {
    List<String> out = new ArrayList<>();
    try (Connection c = stack.dataSource().getConnection(); var ps = c.prepareStatement("""
        SELECT r.code FROM user_company_roles ucr JOIN roles r ON r.id = ucr.role_id
        WHERE ucr.user_id = ? AND ucr.company_id = ? ORDER BY r.code""")) {
      ps.setLong(1, userId);
      ps.setLong(2, company);
      try (var rs = ps.executeQuery()) {
        while (rs.next()) {
          out.add(rs.getString(1));
        }
      }
    }
    return out;
  }

  private static Map<String, String> overrides(long userId, long company) throws SQLException {
    Map<String, String> out = new TreeMap<>();
    try (Connection c = stack.dataSource().getConnection(); var ps = c.prepareStatement(
        "SELECT permission, effect FROM user_permission_overrides WHERE user_id = ? AND company_id = ?")) {
      ps.setLong(1, userId);
      ps.setLong(2, company);
      try (var rs = ps.executeQuery()) {
        while (rs.next()) {
          out.put(rs.getString(1), rs.getString(2));
        }
      }
    }
    return out;
  }

  private static List<String> audited(long userId, long company) {
    AuditLog audit = stack.services().get(AuditLog.class);
    return new UnitOfWorkFactory(stack.dataSource()).executeReadOnly(u -> audit.history(u, "user", userId, company,
        100, 0)).stream().map(AuditRecord::action).toList();
  }

  // ---- one company's roles ----

  @Test
  void aCompanySeesAndGivesOnlyItsOwnRoles() throws Exception {
    String both = stack.login("BOTH", PASSWORD);
    JsonNode acme = expect(200, send("QUERY", "/access/roles", "{}", both, ACME)).get("data");
    List<Long> ids = new ArrayList<>();
    acme.forEach(r -> ids.add(r.get("id").asLong()));
    // ACME's seeded roles (other tests may add some), and none of SYSTEM's, BETA's or GAMMA's
    assertTrue(ids.containsAll(List.of(TestSeed.administratorRoleId(ACME), 10L, 11L, 12L)), ids.toString());
    for (long other : List.of(1L, 20L, 21L, 22L, 23L, 31L, TestSeed.administratorRoleId(BETA))) {
      assertTrue(!ids.contains(other), ids.toString());
    }
    // BETA's READER, by id, from ACME
    assertRejected(404, "NOT_FOUND", send("GET", "/access/roles/21", null, both, ACME));
    assertRejected(404, "NOT_FOUND", send("GET", "/access/roles/21/permissions", null, both, ACME));
  }

  @Test
  void theSameCodeMayBeCreatedInEachCompanyAndChangesStayInIt() throws Exception {
    String both = stack.login("BOTH", PASSWORD);
    long inAcme = expect(201, send("POST", "/access/roles",
        "{\"code\":\"AUDITOR\",\"name\":\"Auditor\",\"permissions\":[\"" + PRODUCT_READ + "\"]}", both, ACME))
        .get("id").asLong();
    long inBeta = expect(201, send("POST", "/access/roles",
        "{\"code\":\"AUDITOR\",\"name\":\"Auditor\",\"permissions\":[\"" + PRODUCT_READ + "\"]}", both, BETA))
        .get("id").asLong();
    assertTrue(inAcme != inBeta);
    assertRejected(422, "ALREADY_EXISTS", send("POST", "/access/roles",
        "{\"code\":\"AUDITOR\",\"name\":\"Again\"}", both, ACME));

    expect(200, send("PATCH", "/access/roles/" + inAcme, "{\"version\":0,\"name\":\"ACME auditor\"}", both, ACME));
    assertEquals("Auditor", expect(200, send("GET", "/access/roles/" + inBeta, null, both, BETA)).get("name")
        .asText());
    // not reachable from the other company, even to change it
    assertRejected(404, "NOT_FOUND", send("PATCH", "/access/roles/" + inBeta, "{\"version\":0,\"name\":\"X\"}",
        both, ACME));
  }

  @Test
  void aMemberCanOnlyHoldTheirCompanysRoles() throws Exception {
    String only = stack.login("ONLY", PASSWORD);
    // BETA_ONLY is BETA's: as unknown in ACME as NOWHERE, which no company has
    assertRejected(422, "ROLE_NOT_FOUND", send("PUT", "/access/members/" + TARGET,
        "{\"roles\":[\"READER\",\"BETA_ONLY\"]}", only, ACME));
    JsonNode body = assertRejected(422, "ROLE_NOT_FOUND", send("PUT", "/access/members/" + TARGET,
        "{\"roles\":[\"READER\",\"NOWHERE\"]}", only, ACME));
    assertEquals("roles", body.get("errors").get(0).get("field").asText());

    // the database refuses it whatever the code does: ACME's membership, BETA's role
    try (Connection c = stack.dataSource().getConnection(); Statement st = c.createStatement()) {
      assertThrows(SQLIntegrityConstraintViolationException.class, () -> st.executeUpdate("""
          INSERT INTO user_company_roles (user_id, company_id, role_id, created_at, created_by)
          VALUES (5, 2, 21, UTC_TIMESTAMP(), 1)"""));
      assertThrows(SQLIntegrityConstraintViolationException.class, () -> st.executeUpdate("""
          INSERT INTO role_permissions (role_id, company_id, permission, created_at, created_by)
          VALUES (21, 2, 'x', UTC_TIMESTAMP(), 1)"""));
    }
  }

  @Test
  void aDiscountLimitBelongsToItsRolesCompany() throws Exception {
    try (Connection c = stack.dataSource().getConnection(); Statement st = c.createStatement()) {
      assertThrows(SQLIntegrityConstraintViolationException.class, () -> st.executeUpdate("""
          INSERT INTO discount_limits (company_id, version, role_id, max_line_discount_percent,
            max_document_discount_percent, may_override_price, max_price_override_percent, may_sell_below_cost,
            may_use_historical_price, may_adjust_price, created_at, created_by, updated_at, updated_by,
            is_enabled, live_key)
          VALUES (2, 0, 21, 0, 0, FALSE, 0, FALSE, FALSE, FALSE, UTC_TIMESTAMP(), 1, UTC_TIMESTAMP(), 1, TRUE, 1)"""));
    }
  }

  // ---- across companies ----

  @Test
  void aManagerInEachCompanyGivesTheRoleInAllOfThemAtOnce() throws Exception {
    String both = stack.login("BOTH", PASSWORD);
    // NEWBIE is a member of neither yet; BOTH's request company plays no part
    JsonNode members = expect(200, send("POST", "/access/users/" + NEWBIE + "/assign-role",
        "{\"role\":\"reader\",\"companies\":[3,2]}", both, ACME)).get("data");
    assertEquals(2, members.size());
    assertEquals(ACME, members.get(0).get("companyId").asLong());
    assertEquals(BETA, members.get(1).get("companyId").asLong());
    assertEquals(11, members.get(0).get("roles").get(0).get("id").asLong()); // each company's own READER
    assertEquals(21, members.get(1).get("roles").get(0).get("id").asLong());
    assertEquals(List.of(PRODUCT_READ), List.of(members.get(1).get("permissions").get(0).asText()));
    assertEquals(List.of("ROLE_ASSIGNED", "MEMBERSHIP_GRANTED"), audited(NEWBIE, ACME));
    assertEquals(List.of("ROLE_ASSIGNED", "MEMBERSHIP_GRANTED"), audited(NEWBIE, BETA));

    // a repeat changes nothing, and records nothing
    expect(200, send("POST", "/access/users/" + NEWBIE + "/assign-role",
        "{\"role\":\"READER\",\"companies\":[2,3]}", both, BETA));
    assertEquals(2, audited(NEWBIE, ACME).size());
  }

  @Test
  void oneCompanyRefusedWritesNothingInTheOthers() throws Exception {
    String only = stack.login("ONLY", PASSWORD);
    assertRejected(403, "CANNOT_MANAGE_COMPANY", send("POST",
        "/access/users/" + WIPE + "/assign-role", "{\"role\":\"READER\",\"companies\":[2,3]}", only, ACME));
    assertEquals(List.of("READER"), roles(WIPE, ACME)); // ACME's part was rolled back

    String both = stack.login("BOTH", PASSWORD);
    JsonNode body = assertRejected(422, "ROLE_NOT_FOUND", send("POST", "/access/users/" + WIPE + "/assign-role",
        "{\"role\":\"BETA_ONLY\",\"companies\":[2,3]}", both, ACME)); // ACME has none
    // where you can't manage access, a missing role isn't even looked for
    assertRejected(403, "CANNOT_MANAGE_COMPANY", send("POST", "/access/users/" + WIPE + "/assign-role",
        "{\"role\":\"CATALOG\",\"companies\":[2,4]}", both, ACME));
    assertEquals("role", body.get("errors").get(0).get("field").asText());
    assertRejected(422, "COMPANY_NOT_FOUND", send("POST", "/access/users/" + WIPE + "/assign-role",
        "{\"role\":\"READER\",\"companies\":[2,99]}", both, ACME));
    assertRejected(422, "INVALID_TYPE", send("POST", "/access/users/" + WIPE + "/assign-role",
        "{\"role\":\"READER\",\"companies\":[]}", both, ACME));
    assertEquals(List.of("READER"), roles(WIPE, ACME));
  }

  @Test
  void youCanOnlyGiveWhatYouHoldInEachCompany() throws Exception {
    String both = stack.login("BOTH", PASSWORD);
    // CATALOG reads categories, which ACCESS doesn't
    assertRejected(403, "CANNOT_GRANT", send("POST", "/access/users/" + NEWBIE + "/assign-role",
        "{\"role\":\"CATALOG\",\"companies\":[2,3]}", both, ACME));
    // GRANTED's GRANT of categories in ACME, copied to BETA, where it is a member of nothing yet
    assertRejected(403, "CANNOT_GRANT", send("POST", "/access/users/" + GRANTED + "/copy-access",
        "{\"from\":2,\"to\":[3]}", both, ACME));
    assertEquals(Map.of(), overrides(GRANTED, BETA));
    assertEquals(List.of(), roles(GRANTED, BETA));
  }

  @Test
  void anInstallAdministratorActsInEveryCompany() throws Exception {
    String root = stack.login("ROOT", PASSWORD);
    // ROOT is a member of no working company: SYSTEM's users.access.manage is enough
    JsonNode members = expect(200, send("POST", "/access/users/" + TARGET + "/assign-role",
        "{\"role\":\"READER\",\"companies\":[3,4]}", root, SystemActor.COMPANY_ID)).get("data");
    assertEquals(List.of(BETA, GAMMA), List.of(members.get(0).get("companyId").asLong(),
        members.get(1).get("companyId").asLong()));
    assertEquals(List.of("READER"), roles(TARGET, GAMMA));
  }

  @Test
  void copyingAccessReplacesRolesAndOverridesInEachTarget() throws Exception {
    String root = stack.login("ROOT", PASSWORD);
    // WIPE has CATALOG in BETA; ACME's READER and TARGET's GRANT replace it
    JsonNode members = expect(200, send("POST", "/access/users/" + WIPE + "/copy-access",
        "{\"from\":2,\"to\":[3]}", root, SystemActor.COMPANY_ID)).get("data");
    assertEquals(1, members.size());
    assertEquals(List.of("READER"), roles(WIPE, BETA));
    assertEquals(Map.of(), overrides(WIPE, BETA));

    expect(200, send("POST", "/access/users/" + TARGET + "/copy-access", "{\"from\":2,\"to\":[3]}", root,
        SystemActor.COMPANY_ID));
    assertEquals(List.of("READER"), roles(TARGET, BETA));
    assertEquals(Map.of(CATEGORY_READ, "GRANT"), overrides(TARGET, BETA));
    assertEquals(Map.of(CATEGORY_READ, "GRANT"), overrides(TARGET, ACME)); // the source is untouched

    assertRejected(422, "SAME_COMPANY", send("POST", "/access/users/" + TARGET + "/copy-access",
        "{\"from\":2,\"to\":[2,3]}", root, SystemActor.COMPANY_ID));
    assertRejected(422, "NOT_A_MEMBER", send("POST", "/access/users/" + NEWBIE + "/copy-access",
        "{\"from\":4,\"to\":[3]}", root, SystemActor.COMPANY_ID));
    // GAMMA has READER but no ACCESS: BOTH's ACCESS in ACME can't be copied there
    JsonNode body = assertRejected(422, "ROLE_NOT_FOUND", send("POST", "/access/users/" + BOTH + "/copy-access",
        "{\"from\":2,\"to\":[4]}", root, SystemActor.COMPANY_ID));
    assertEquals("to", body.get("errors").get(0).get("field").asText());
  }

  @Test
  void theServersOwnUserGetsNoAccess() throws Exception {
    String root = stack.login("ROOT", PASSWORD);
    assertRejected(422, "RESERVED_USER", send("POST", "/access/users/" + SystemActor.USER_ID + "/assign-role",
        "{\"role\":\"READER\",\"companies\":[2]}", root, SystemActor.COMPANY_ID));
  }
}
