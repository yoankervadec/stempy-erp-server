package com.lesconstructionssapete.stempyerpserver.modules.users;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;

/**
 * The access admin API against the real schema (docs/ARCHITECTURE.md
 * §16.15): user accounts, roles and the company's members, and the three
 * rules every change obeys: no escalation, no taking over a stronger
 * account, no lockout. Changes apply on the next request (cache
 * invalidation; the production TTL is used).
 *
 * Tests that change access work on users and roles they create, so they
 * don't depend on each other.
 */
class AccessAdminRoutesMySqlTest {

  private static final String PASSWORD = "correct horse battery";
  private static final String PRODUCT_READ = "masterdata.product.read";
  private static final String PRODUCT_CREATE = "masterdata.product.create";
  private static final String CATEGORY_READ = "masterdata.productCategory.read";

  private static MySqlTestStack stack;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(AccessAdminRoutesMySqlTest.class, AuthSettings.defaults(),
        AccessAdminRoutesMySqlTest::seed);
    for (String userNo : List.of("ADMIN", "MANAGER", "CLERK", "BOSS")) {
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
   * user     ACME (1)                    BETA (2)
   * ADMIN    ADMINISTRATOR
   * MANAGER  ACCESS (manages access, users and roles; reads products)
   * CLERK    READER (reads products)
   * BOSS     READER                      ADMINISTRATOR (the only access manager there)
   * </pre>
   */
  private static void seed(Statement st) throws SQLException {
    st.execute("INSERT INTO companies (id, code, description, is_enabled, version, base_currency_code, default_language, time_zone, created_at, updated_at, country_code) VALUES (1, 'ACME', 'Acme', TRUE, 0, 'CAD', 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA'),"
        + " (2, 'BETA', 'Beta', TRUE, 0, 'CAD', 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA')");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'ADMIN', 'Admin', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 1, 'MANAGER', 'Manager', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (3, 1, 'CLERK', 'Clerk', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (4, 2, 'BOSS', 'Boss', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES (1, 1, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP()), (3, 1, TRUE, UTC_TIMESTAMP()), (4, 1, TRUE, UTC_TIMESTAMP()), (4, 2, TRUE, UTC_TIMESTAMP())");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (10, 'ACCESS', 'Access manager', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (11, 'READER', 'Reader', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute(String.format("""
        INSERT INTO role_permissions (role_id, permission) VALUES
          (10, 'users.access.read'), (10, 'users.access.manage'), (10, 'users.role.read'),
          (10, 'users.role.manage'), (10, 'users.user.read'), (10, 'users.user.manage'), (10, '%1$s'),
          (11, '%1$s')""", PRODUCT_READ));
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES
          (1, 1, (SELECT id FROM roles WHERE code = 'ADMINISTRATOR'), UTC_TIMESTAMP()), (2, 1, 10, UTC_TIMESTAMP()), (3, 1, 11, UTC_TIMESTAMP()), (4, 1, 11, UTC_TIMESTAMP()),
          (4, 2, (SELECT id FROM roles WHERE code = 'ADMINISTRATOR'), UTC_TIMESTAMP())""");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body, String token, Long company)
      throws Exception {
    return stack.send(method, path, body, token, company);
  }

  private static JsonNode expect(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return r.body().isEmpty() ? null : MySqlTestStack.json(r);
  }

  private static void assertRejected(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
  }

  private static List<String> texts(JsonNode array) {
    List<String> out = new ArrayList<>();
    array.forEach(n -> out.add(n.asText()));
    return out;
  }

  /** Creates a user with a password, member of nothing; returns its id. */
  private static long newUser(String token, String userNo) throws Exception {
    JsonNode created = expect(201, send("POST", "/access/users",
        "{\"userNo\":\"" + userNo + "\",\"name\":\"" + userNo + "\"}", token, 1L));
    long id = created.get("id").asLong();
    expect(204, send("POST", "/access/users/" + id + "/password", "{\"password\":\"" + PASSWORD + "\"}", token, 1L));
    return id;
  }

  private static JsonNode putMember(String token, long company, long userId, String body) throws Exception {
    return expect(200, send("PUT", "/access/members/" + userId, body, token, company));
  }

  // ---- user accounts ----

  @Test
  void aNewUserCanLogInOnceItHasAPasswordAndAccess() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    long id = newUser(admin, "NEWUSER");
    // no company yet: logging in fails like a wrong password would
    assertRejected(401, "INVALID_CREDENTIALS", stack.send("POST", "/auth/login",
        MySqlTestStack.loginBody("NEWUSER", PASSWORD), null));

    JsonNode member = putMember(admin, 1, id, "{\"roles\":[\"reader\"]}");
    assertTrue(member.get("isEnabled").asBoolean());
    assertEquals("READER", member.get("roles").get(0).get("code").asText());
    assertEquals(List.of(PRODUCT_READ), texts(member.get("permissions")));

    String token = stack.login("NEWUSER", PASSWORD);
    JsonNode me = expect(200, send("GET", "/auth/me", null, token, null)); // ACME became the default
    assertEquals("ACME", me.get("company").get("code").asText());
    expect(200, send("QUERY", "/masterdata/products", "", token, null));
  }

  @Test
  void userNumbersAreUniqueWhateverTheCaseAndSystemIsReserved() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);

    JsonNode e = expect(422, send("POST", "/access/users", "{\"userNo\":\"admin\",\"name\":\"Again\"}", admin, 1L));
    assertEquals("ALREADY_EXISTS", e.get("errors").get(0).get("code").asText());
    e = expect(422, send("POST", "/access/users", "{\"userNo\":\"system\",\"name\":\"Me\"}", admin, 1L));
    assertEquals("RESERVED_USER", e.get("errors").get(0).get("code").asText());
    e = expect(422, send("POST", "/access/users", "{\"userNo\":\"has space\",\"name\":\"X\"}", admin, 1L));
    assertEquals("INVALID_FORMAT", e.get("errors").get(0).get("code").asText());
  }

  @Test
  void disablingAUserEndsTheirSessionsAndAStaleVersionIsAConflict() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    long id = newUser(admin, "TEMP");
    putMember(admin, 1, id, "{\"roles\":[\"READER\"]}");
    String token = stack.login("TEMP", PASSWORD);
    expect(200, send("GET", "/auth/me", null, token, null));

    JsonNode row = expect(200, send("GET", "/access/users/" + id, null, admin, 1L));
    int version = row.get("version").asInt();
    JsonNode changed = expect(200, send("PATCH", "/access/users/" + id,
        "{\"version\":" + version + ",\"isEnabled\":false,\"name\":\"Temp\"}", admin, 1L));
    assertFalse(changed.get("isEnabled").asBoolean());
    assertEquals("Temp", changed.get("name").asText());

    assertEquals(401, send("GET", "/auth/me", null, token, null).statusCode());
    assertRejected(409, "VERSION_CONFLICT", send("PATCH", "/access/users/" + id,
        "{\"version\":" + version + ",\"isEnabled\":true}", admin, 1L));
    assertRejected(422, "VALIDATION_FAILED", send("PATCH", "/access/users/" + id,
        "{\"version\":" + (version + 1) + ",\"userNo\":\"OTHER\"}", admin, 1L));
  }

  @Test
  void noOneCanTakeOverAnAccountStrongerThanTheirs() throws Exception {
    String manager = stack.login("MANAGER", PASSWORD);

    // BOSS administers BETA, where MANAGER has nothing: not their password to set
    assertRejected(403, "CANNOT_MANAGE_USER", send("POST", "/access/users/4/password",
        "{\"password\":\"" + PASSWORD + "\"}", manager, 1L));
    // ADMIN holds every permission in ACME, MANAGER only some
    assertRejected(403, "CANNOT_MANAGE_USER", send("PATCH", "/access/users/1",
        "{\"version\":0,\"isEnabled\":false}", manager, 1L));
    // CLERK holds less than MANAGER: fine
    expect(204, send("POST", "/access/users/3/password", "{\"password\":\"" + PASSWORD + "\"}", manager, 1L));
    stack.login("CLERK", PASSWORD);
  }

  @Test
  void passwordsAreCheckedAndWritesNeedThePermission() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    String clerk = stack.login("CLERK", PASSWORD);

    assertRejected(422, "VALIDATION_FAILED", send("POST", "/access/users/3/password", "{\"password\":\"short\"}",
        admin, 1L));
    assertRejected(403, "PERMISSION_DENIED", send("POST", "/access/users", "{\"userNo\":\"X\",\"name\":\"X\"}",
        clerk, 1L));
    assertRejected(403, "PERMISSION_DENIED", send("GET", "/access/members", null, clerk, 1L));
    assertRejected(404, "NOT_FOUND", send("PATCH", "/access/users/999", "{\"version\":0}", admin, 1L));
  }

  // ---- members ----

  @Test
  void membersListTheirRolesOverridesAndPermissions() throws Exception {
    String manager = stack.login("MANAGER", PASSWORD);

    JsonNode data = expect(200, send("GET", "/access/members", null, manager, 1L)).get("data");
    List<String> userNos = new ArrayList<>();
    data.forEach(m -> userNos.add(m.get("userNo").asText()));
    assertTrue(userNos.containsAll(List.of("ADMIN", "BOSS", "CLERK", "MANAGER")), userNos.toString());

    JsonNode boss = expect(200, send("GET", "/access/members/4", null, manager, 1L));
    assertEquals("READER", boss.get("roles").get(0).get("code").asText()); // ACME's roles, not BETA's
    assertEquals(List.of(PRODUCT_READ), texts(boss.get("permissions")));
    assertRejected(404, "NOT_FOUND", send("GET", "/access/members/999", null, manager, 1L));
  }

  @Test
  void youCanOnlyGiveWhatYouHold() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    String manager = stack.login("MANAGER", PASSWORD);
    long id = newUser(admin, "GIVEN");

    assertRejected(403, "CANNOT_GRANT", send("PUT", "/access/members/" + id, "{\"roles\":[\"ADMINISTRATOR\"]}",
        manager, 1L));
    assertRejected(403, "CANNOT_GRANT", send("PUT", "/access/members/" + id,
        "{\"overrides\":{\"" + PRODUCT_CREATE + "\":\"GRANT\"}}", manager, 1L));
    // nor to themselves
    assertRejected(403, "CANNOT_GRANT", send("PUT", "/access/members/2",
        "{\"overrides\":{\"" + PRODUCT_CREATE + "\":\"GRANT\"}}", manager, 1L));

    JsonNode member = putMember(manager, 1, id, "{\"roles\":[\"READER\"],\"overrides\":{\"" + PRODUCT_READ
        + "\":\"DENY\"}}");
    assertEquals(List.of(), texts(member.get("permissions")));
    assertEquals("DENY", member.get("overrides").get(PRODUCT_READ).asText());
    member = putMember(manager, 1, id, "{\"overrides\":{}}"); // taking the DENY away gives back only READER's
    assertEquals(List.of(PRODUCT_READ), texts(member.get("permissions")));
  }

  @Test
  void unknownRolesAndPermissionsAreRefused() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);

    JsonNode e = expect(422, send("PUT", "/access/members/3", "{\"roles\":[\"NOPE\"]}", admin, 1L));
    assertEquals("ROLE_NOT_FOUND", e.get("errors").get(0).get("code").asText());
    e = expect(422, send("PUT", "/access/members/3", "{\"overrides\":{\"no.such.thing\":\"GRANT\"}}", admin, 1L));
    assertEquals("UNKNOWN_PERMISSION", e.get("errors").get(0).get("code").asText());
    e = expect(422, send("PUT", "/access/members/3", "{\"overrides\":{\"" + PRODUCT_READ + "\":\"MAYBE\"}}",
        admin, 1L));
    assertEquals("INVALID_VALUE", e.get("errors").get(0).get("code").asText());
    assertRejected(404, "USER_NOT_FOUND", send("PUT", "/access/members/999", "{\"isEnabled\":true}", admin, 1L));
  }

  @Test
  void theLastAccessManagerCantLockTheCompanyOut() throws Exception {
    String boss = stack.login("BOSS", PASSWORD);

    assertRejected(409, "LAST_ACCESS_MANAGER", send("PUT", "/access/members/4", "{\"isEnabled\":false}", boss, 2L));
    assertRejected(409, "LAST_ACCESS_MANAGER", send("PUT", "/access/members/4", "{\"roles\":[]}", boss, 2L));
    assertRejected(409, "LAST_ACCESS_MANAGER", send("PUT", "/access/members/4",
        "{\"overrides\":{\"users.access.manage\":\"DENY\"}}", boss, 2L));
    // nothing was written
    assertEquals("ADMINISTRATOR", expect(200, send("GET", "/access/members/4", null, boss, 2L))
        .get("roles").get(0).get("code").asText());
  }

  @Test
  void aMembershipCanBeDisabledAndEnabledAgain() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    long id = newUser(admin, "COMEGO");
    putMember(admin, 1, id, "{\"roles\":[\"READER\"]}");
    String token = stack.login("COMEGO", PASSWORD);
    expect(200, send("GET", "/auth/me", null, token, null));

    JsonNode off = putMember(admin, 1, id, "{\"isEnabled\":false}");
    assertFalse(off.get("isEnabled").asBoolean());
    assertEquals(List.of(), texts(off.get("permissions")));
    assertRejected(403, "COMPANY_ACCESS_DENIED", send("GET", "/auth/me", null, token, 1L));

    putMember(admin, 1, id, "{\"isEnabled\":true}");
    expect(200, send("QUERY", "/masterdata/products", "", token, 1L));
  }

  // ---- roles ----

  @Test
  void rolesCanOnlyGiveWhatTheirAuthorHolds() throws Exception {
    String manager = stack.login("MANAGER", PASSWORD);

    assertRejected(403, "CANNOT_GRANT", send("POST", "/access/roles",
        "{\"code\":\"EVERYTHING\",\"name\":\"Everything\",\"allPermissions\":true}", manager, 1L));
    assertRejected(403, "CANNOT_GRANT", send("POST", "/access/roles",
        "{\"code\":\"CREATOR\",\"name\":\"Creator\",\"permissions\":[\"" + PRODUCT_CREATE + "\"]}", manager, 1L));
    // their own role can't grow either
    assertRejected(403, "CANNOT_GRANT", send("PATCH", "/access/roles/10",
        "{\"version\":0,\"permissions\":[\"users.access.manage\",\"" + PRODUCT_CREATE + "\"]}", manager, 1L));

    JsonNode created = expect(201, send("POST", "/access/roles",
        "{\"code\":\"VIEWER\",\"name\":\"Viewer\",\"permissions\":[\"" + PRODUCT_READ + "\"]}", manager, 1L));
    assertEquals("VIEWER", created.get("code").asText());
    assertTrue(created.get("isEnabled").asBoolean());
  }

  @Test
  void aRoleChangeAppliesOnTheNextRequest() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    long roleId = expect(201, send("POST", "/access/roles",
        "{\"code\":\"CATALOG\",\"name\":\"Catalog\",\"permissions\":[\"" + PRODUCT_READ + "\"]}", admin, 1L))
        .get("id").asLong();
    long userId = newUser(admin, "CATUSER");
    putMember(admin, 1, userId, "{\"roles\":[\"CATALOG\"]}");
    String token = stack.login("CATUSER", PASSWORD);
    assertEquals(List.of(PRODUCT_READ), texts(expect(200, send("GET", "/auth/me", null, token, null))
        .get("permissions"))); // now cached

    JsonNode changed = expect(200, send("PATCH", "/access/roles/" + roleId,
        "{\"version\":0,\"name\":\"Catalogue\",\"permissions\":[\"" + PRODUCT_READ + "\",\"" + CATEGORY_READ
            + "\"]}", admin, 1L));
    assertEquals(1, changed.get("version").asInt());
    assertEquals(List.of(PRODUCT_READ, CATEGORY_READ),
        texts(expect(200, send("GET", "/auth/me", null, token, null)).get("permissions")));

    JsonNode perms = expect(200, send("GET", "/access/roles/" + roleId + "/permissions", null, admin, 1L));
    assertEquals(2, perms.get("permissions").size());
    assertEquals(CATEGORY_READ, perms.get("permissions").get(1).get("name").asText());

    // disabled: gives nothing
    expect(200, send("PATCH", "/access/roles/" + roleId, "{\"version\":1,\"isEnabled\":false}", admin, 1L));
    assertEquals(List.of(), texts(expect(200, send("GET", "/auth/me", null, token, null)).get("permissions")));
    assertRejected(409, "VERSION_CONFLICT", send("PATCH", "/access/roles/" + roleId,
        "{\"version\":1,\"isEnabled\":true}", admin, 1L));
  }

  @Test
  void disablingTheOnlyManagersRoleIsALockout() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    // BETA's only manager is BOSS, through ADMINISTRATOR
    long administrator = expect(200, send("QUERY", "/access/roles",
        "{\"where\":{\"field\":\"code\",\"op\":\"equals\",\"value\":\"ADMINISTRATOR\"}}", admin, 1L))
        .get("data").get(0).get("id").asLong();
    assertRejected(409, "LAST_ACCESS_MANAGER", send("PATCH", "/access/roles/" + administrator,
        "{\"version\":0,\"isEnabled\":false}", admin, 1L));
  }

  @Test
  void metaOffersUserAndRoleWritesToManagersOnly() throws Exception {
    String manager = stack.login("MANAGER", PASSWORD);
    String clerk = stack.login("CLERK", PASSWORD);

    JsonNode user = metaResource(manager, "user");
    JsonNode role = metaResource(manager, "role");
    assertEquals("users", user.get("module").asText());
    assertTrue(user.get("can").get("create").asBoolean() && user.get("can").get("update").asBoolean());
    assertFalse(user.get("can").get("delete").asBoolean());
    assertTrue(role.get("can").get("create").asBoolean());
    JsonNode setPassword = user.get("actions").get(0);
    assertEquals("setPassword", setPassword.get("name").asText());
    assertTrue(setPassword.get("params").get(0).get("secret").asBoolean()); // the client masks it
    JsonNode permissionsTab = role.get("layout").get("tabs").get(0);
    assertEquals("permissions", permissionsTab.get("name").asText());
    assertTrue(permissionsTab.get("custom").asBoolean());
    assertEquals("Permission", permissionsTab.get("texts").get("permission").asText());
    // CLERK may read neither, so neither is listed
    assertEquals(null, metaResource(clerk, "user"));
    assertEquals(null, metaResource(clerk, "role"));
  }

  @Test
  void metaDescribesTheMembersScreen() throws Exception {
    String manager = stack.login("MANAGER", PASSWORD);
    String clerk = stack.login("CLERK", PASSWORD);

    JsonNode screen = expect(200, send("GET", "/meta", null, manager, 1L)).get("screens").get(0);
    assertEquals("member", screen.get("key").asText());
    assertEquals("users", screen.get("module").asText());
    assertEquals("/access/members", screen.get("path").asText());
    assertTrue(screen.get("can").get("manage").asBoolean());
    assertEquals("Rôles", screen.get("texts").get("roles").asText()); // ACME's language: French by default
    assertEquals("Refusée", screen.get("values").get("effect").get(1).get("label").asText());
    // its fields: what PUT takes is writable for a manager, the rest is shown only
    JsonNode fields = screen.get("fields").get("member");
    List<String> names = new ArrayList<>();
    fields.forEach(f -> names.add(f.get("name").asText()));
    assertEquals(List.of("userNo", "name", "userEnabled", "isEnabled", "roles", "overrides", "permissions"), names);
    assertEquals("{\"create\":false,\"update\":false}", fields.get(0).get("writable").toString());
    assertEquals("{\"create\":true,\"update\":true}", fields.get(3).get("writable").toString());
    JsonNode roles = fields.get(4);
    assertTrue(roles.get("multiple").asBoolean());
    assertEquals("{\"resource\":\"role\",\"field\":\"code\",\"where\":[{\"field\":\"isEnabled\",\"value\":true}]}",
        roles.get("lookup").toString());
    assertEquals("map", fields.get(5).get("type").asText());
    assertEquals("Accordée", fields.get(5).get("values").get(0).get("label").asText());
    assertEquals("Rôles", roles.get("label").asText());
    assertEquals("[]", expect(200, send("GET", "/meta", null, clerk, 1L)).get("screens").toString());
  }

  private static JsonNode metaResource(String token, String key) throws Exception {
    for (JsonNode r : expect(200, send("GET", "/meta", null, token, 1L)).get("resources")) {
      if (r.get("key").asText().equals(key)) {
        return r;
      }
    }
    return null;
  }

  @Test
  void theCatalogueListsEveryDeclaredPermission() throws Exception {
    String manager = stack.login("MANAGER", PASSWORD);
    String clerk = stack.login("CLERK", PASSWORD);

    JsonNode data = expect(200, send("GET", "/access/permissions", null, manager, 1L)).get("data");
    List<String> names = new ArrayList<>();
    data.forEach(p -> names.add(p.get("name").asText()));
    assertTrue(names.containsAll(List.of("users.access.manage", "users.role.manage", PRODUCT_READ)), names.toString());
    assertFalse(data.get(0).get("description").asText().isBlank());
    assertRejected(403, "PERMISSION_DENIED", send("GET", "/access/permissions", null, clerk, 1L));
  }
}
