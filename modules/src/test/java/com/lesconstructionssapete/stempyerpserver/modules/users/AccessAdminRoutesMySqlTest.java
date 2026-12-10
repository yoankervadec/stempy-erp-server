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
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;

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
   * user     ACME                        BETA
   * ADMIN    ADMINISTRATOR
   * MANAGER  ACCESS (manages access, users and roles; reads products)
   * CLERK    READER (reads products)
   * BOSS     READER                      ADMINISTRATOR (the only access manager there)
   * </pre>
   */
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2, BETA = 3;
  private static final long ADMIN = 2, MANAGER = 3, CLERK = 4, BOSS = 5;

  private static void seed(Statement st) throws SQLException {
    TestSeed seed = TestSeed.on(st);
    seed.company(ACME, "ACME", "description", "Acme").company(BETA, "BETA", "description", "Beta");
    seed.user(ADMIN, "ADMIN", "Admin", ACME).user(MANAGER, "MANAGER", "Manager", ACME)
        .user(CLERK, "CLERK", "Clerk", ACME).user(BOSS, "BOSS", "Boss", BETA);
    seed.member(ADMIN, ACME).member(MANAGER, ACME).member(CLERK, ACME).member(BOSS, ACME).member(BOSS, BETA);
    seed.role(ACME, 10, "ACCESS", List.of("users.access.read", "users.access.manage", "users.role.read",
        "users.role.manage", "users.user.read", "users.user.manage", PRODUCT_READ), "name", "Access manager");
    seed.role(ACME, 11, "READER", List.of(PRODUCT_READ), "name", "Reader");
    seed.administrator(ADMIN, ACME).assign(MANAGER, ACME, 10).assign(CLERK, ACME, 11).assign(BOSS, ACME, 11)
        .administrator(BOSS, BETA);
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
        "{\"userNo\":\"" + userNo + "\",\"name\":\"" + userNo + "\"}", token, ACME));
    long id = created.get("id").asLong();
    expect(204, send("POST", "/access/users/" + id + "/password", "{\"password\":\"" + PASSWORD + "\"}", token, ACME));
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

    JsonNode member = putMember(admin, ACME, id, "{\"roles\":[\"reader\"]}");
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

    JsonNode e = expect(422, send("POST", "/access/users", "{\"userNo\":\"admin\",\"name\":\"Again\"}", admin, ACME));
    assertEquals("ALREADY_EXISTS", e.get("errors").get(0).get("code").asText());
    e = expect(422, send("POST", "/access/users", "{\"userNo\":\"system\",\"name\":\"Me\"}", admin, ACME));
    assertEquals("RESERVED_USER", e.get("errors").get(0).get("code").asText());
    e = expect(422, send("POST", "/access/users", "{\"userNo\":\"has space\",\"name\":\"X\"}", admin, ACME));
    assertEquals("INVALID_FORMAT", e.get("errors").get(0).get("code").asText());
  }

  @Test
  void disablingAUserEndsTheirSessionsAndAStaleVersionIsAConflict() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    long id = newUser(admin, "TEMP");
    putMember(admin, ACME, id, "{\"roles\":[\"READER\"]}");
    String token = stack.login("TEMP", PASSWORD);
    expect(200, send("GET", "/auth/me", null, token, null));

    JsonNode row = expect(200, send("GET", "/access/users/" + id, null, admin, ACME));
    int version = row.get("version").asInt();
    JsonNode changed = expect(200, send("PATCH", "/access/users/" + id,
        "{\"version\":" + version + ",\"isEnabled\":false,\"name\":\"Temp\"}", admin, ACME));
    assertFalse(changed.get("isEnabled").asBoolean());
    assertEquals("Temp", changed.get("name").asText());

    assertEquals(401, send("GET", "/auth/me", null, token, null).statusCode());
    assertRejected(409, "VERSION_CONFLICT", send("PATCH", "/access/users/" + id,
        "{\"version\":" + version + ",\"isEnabled\":true}", admin, ACME));
    assertRejected(422, "VALIDATION_FAILED", send("PATCH", "/access/users/" + id,
        "{\"version\":" + (version + 1) + ",\"userNo\":\"OTHER\"}", admin, ACME));
  }

  @Test
  void noOneCanTakeOverAnAccountStrongerThanTheirs() throws Exception {
    String manager = stack.login("MANAGER", PASSWORD);

    // BOSS administers BETA, where MANAGER has nothing: not their password to set
    assertRejected(403, "CANNOT_MANAGE_USER", send("POST", "/access/users/" + BOSS + "/password",
        "{\"password\":\"" + PASSWORD + "\"}", manager, ACME));
    // ADMIN holds every permission in ACME, MANAGER only some
    assertRejected(403, "CANNOT_MANAGE_USER", send("PATCH", "/access/users/" + ADMIN,
        "{\"version\":0,\"isEnabled\":false}", manager, ACME));
    // CLERK holds less than MANAGER: fine
    expect(204, send("POST", "/access/users/" + CLERK + "/password", "{\"password\":\"" + PASSWORD + "\"}", manager, ACME));
    stack.login("CLERK", PASSWORD);
  }

  @Test
  void passwordsAreCheckedAndWritesNeedThePermission() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    String clerk = stack.login("CLERK", PASSWORD);

    assertRejected(422, "VALIDATION_FAILED", send("POST", "/access/users/" + CLERK + "/password", "{\"password\":\"short\"}",
        admin, ACME));
    assertRejected(403, "PERMISSION_DENIED", send("POST", "/access/users", "{\"userNo\":\"X\",\"name\":\"X\"}",
        clerk, ACME));
    assertRejected(403, "PERMISSION_DENIED", send("GET", "/access/members", null, clerk, ACME));
    assertRejected(404, "NOT_FOUND", send("PATCH", "/access/users/999", "{\"version\":0}", admin, ACME));
  }

  // ---- members ----

  @Test
  void membersListTheirRolesOverridesAndPermissions() throws Exception {
    String manager = stack.login("MANAGER", PASSWORD);

    JsonNode data = expect(200, send("GET", "/access/members", null, manager, ACME)).get("data");
    List<String> userNos = new ArrayList<>();
    data.forEach(m -> userNos.add(m.get("userNo").asText()));
    assertTrue(userNos.containsAll(List.of("ADMIN", "BOSS", "CLERK", "MANAGER")), userNos.toString());

    JsonNode boss = expect(200, send("GET", "/access/members/" + BOSS, null, manager, ACME));
    assertEquals("READER", boss.get("roles").get(0).get("code").asText()); // ACME's roles, not BETA's
    assertEquals(List.of(PRODUCT_READ), texts(boss.get("permissions")));
    assertRejected(404, "NOT_FOUND", send("GET", "/access/members/999", null, manager, ACME));
  }

  @Test
  void youCanOnlyGiveWhatYouHold() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    String manager = stack.login("MANAGER", PASSWORD);
    long id = newUser(admin, "GIVEN");

    assertRejected(403, "CANNOT_GRANT", send("PUT", "/access/members/" + id, "{\"roles\":[\"ADMINISTRATOR\"]}",
        manager, ACME));
    assertRejected(403, "CANNOT_GRANT", send("PUT", "/access/members/" + id,
        "{\"overrides\":{\"" + PRODUCT_CREATE + "\":\"GRANT\"}}", manager, ACME));
    // nor to themselves
    assertRejected(403, "CANNOT_GRANT", send("PUT", "/access/members/" + MANAGER,
        "{\"overrides\":{\"" + PRODUCT_CREATE + "\":\"GRANT\"}}", manager, ACME));

    JsonNode member = putMember(manager, ACME, id, "{\"roles\":[\"READER\"],\"overrides\":{\"" + PRODUCT_READ
        + "\":\"DENY\"}}");
    assertEquals(List.of(), texts(member.get("permissions")));
    assertEquals("DENY", member.get("overrides").get(PRODUCT_READ).asText());
    member = putMember(manager, ACME, id, "{\"overrides\":{}}"); // taking the DENY away gives back only READER's
    assertEquals(List.of(PRODUCT_READ), texts(member.get("permissions")));
  }

  @Test
  void unknownRolesAndPermissionsAreRefused() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);

    JsonNode e = expect(422, send("PUT", "/access/members/" + CLERK, "{\"roles\":[\"NOPE\"]}", admin, ACME));
    assertEquals("ROLE_NOT_FOUND", e.get("errors").get(0).get("code").asText());
    e = expect(422, send("PUT", "/access/members/" + CLERK, "{\"overrides\":{\"no.such.thing\":\"GRANT\"}}", admin, ACME));
    assertEquals("UNKNOWN_PERMISSION", e.get("errors").get(0).get("code").asText());
    e = expect(422, send("PUT", "/access/members/" + CLERK, "{\"overrides\":{\"" + PRODUCT_READ + "\":\"MAYBE\"}}",
        admin, ACME));
    assertEquals("INVALID_VALUE", e.get("errors").get(0).get("code").asText());
    assertRejected(404, "USER_NOT_FOUND", send("PUT", "/access/members/999", "{\"isEnabled\":true}", admin, ACME));
  }

  @Test
  void theLastAccessManagerCantLockTheCompanyOut() throws Exception {
    String boss = stack.login("BOSS", PASSWORD);

    assertRejected(409, "LAST_ACCESS_MANAGER", send("PUT", "/access/members/" + BOSS, "{\"isEnabled\":false}", boss, BETA));
    assertRejected(409, "LAST_ACCESS_MANAGER", send("PUT", "/access/members/" + BOSS, "{\"roles\":[]}", boss, BETA));
    assertRejected(409, "LAST_ACCESS_MANAGER", send("PUT", "/access/members/" + BOSS,
        "{\"overrides\":{\"users.access.manage\":\"DENY\"}}", boss, BETA));
    // nothing was written
    assertEquals("ADMINISTRATOR", expect(200, send("GET", "/access/members/" + BOSS, null, boss, BETA))
        .get("roles").get(0).get("code").asText());
  }

  @Test
  void aMembershipCanBeDisabledAndEnabledAgain() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    long id = newUser(admin, "COMEGO");
    putMember(admin, ACME, id, "{\"roles\":[\"READER\"]}");
    String token = stack.login("COMEGO", PASSWORD);
    expect(200, send("GET", "/auth/me", null, token, null));

    JsonNode off = putMember(admin, ACME, id, "{\"isEnabled\":false}");
    assertFalse(off.get("isEnabled").asBoolean());
    assertEquals(List.of(), texts(off.get("permissions")));
    assertRejected(403, "COMPANY_ACCESS_DENIED", send("GET", "/auth/me", null, token, ACME));

    putMember(admin, ACME, id, "{\"isEnabled\":true}");
    expect(200, send("QUERY", "/masterdata/products", "", token, ACME));
  }

  // ---- roles ----

  @Test
  void rolesCanOnlyGiveWhatTheirAuthorHolds() throws Exception {
    String manager = stack.login("MANAGER", PASSWORD);

    assertRejected(403, "CANNOT_GRANT", send("POST", "/access/roles",
        "{\"code\":\"EVERYTHING\",\"name\":\"Everything\",\"allPermissions\":true}", manager, ACME));
    assertRejected(403, "CANNOT_GRANT", send("POST", "/access/roles",
        "{\"code\":\"CREATOR\",\"name\":\"Creator\",\"permissions\":[\"" + PRODUCT_CREATE + "\"]}", manager, ACME));
    // their own role can't grow either
    assertRejected(403, "CANNOT_GRANT", send("PATCH", "/access/roles/10",
        "{\"version\":0,\"permissions\":[\"users.access.manage\",\"" + PRODUCT_CREATE + "\"]}", manager, ACME));

    JsonNode created = expect(201, send("POST", "/access/roles",
        "{\"code\":\"VIEWER\",\"name\":\"Viewer\",\"permissions\":[\"" + PRODUCT_READ + "\"]}", manager, ACME));
    assertEquals("VIEWER", created.get("code").asText());
    assertTrue(created.get("isEnabled").asBoolean());
  }

  @Test
  void aRoleChangeAppliesOnTheNextRequest() throws Exception {
    String admin = stack.login("ADMIN", PASSWORD);
    long roleId = expect(201, send("POST", "/access/roles",
        "{\"code\":\"CATALOG\",\"name\":\"Catalog\",\"permissions\":[\"" + PRODUCT_READ + "\"]}", admin, ACME))
        .get("id").asLong();
    long userId = newUser(admin, "CATUSER");
    putMember(admin, ACME, userId, "{\"roles\":[\"CATALOG\"]}");
    String token = stack.login("CATUSER", PASSWORD);
    assertEquals(List.of(PRODUCT_READ), texts(expect(200, send("GET", "/auth/me", null, token, null))
        .get("permissions"))); // now cached

    JsonNode changed = expect(200, send("PATCH", "/access/roles/" + roleId,
        "{\"version\":0,\"name\":\"Catalogue\",\"permissions\":[\"" + PRODUCT_READ + "\",\"" + CATEGORY_READ
            + "\"]}", admin, ACME));
    assertEquals(1, changed.get("version").asInt());
    assertEquals(List.of(PRODUCT_READ, CATEGORY_READ),
        texts(expect(200, send("GET", "/auth/me", null, token, null)).get("permissions")));

    JsonNode perms = expect(200, send("GET", "/access/roles/" + roleId + "/permissions", null, admin, ACME));
    assertEquals(2, perms.get("permissions").size());
    assertEquals(CATEGORY_READ, perms.get("permissions").get(1).get("name").asText());

    // disabled: gives nothing
    expect(200, send("PATCH", "/access/roles/" + roleId, "{\"version\":1,\"isEnabled\":false}", admin, ACME));
    assertEquals(List.of(), texts(expect(200, send("GET", "/auth/me", null, token, null)).get("permissions")));
    assertRejected(409, "VERSION_CONFLICT", send("PATCH", "/access/roles/" + roleId,
        "{\"version\":1,\"isEnabled\":true}", admin, ACME));
  }

  @Test
  void disablingTheOnlyManagersRoleIsALockout() throws Exception {
    String boss = stack.login("BOSS", PASSWORD);
    // BETA's only manager is BOSS, through BETA's own ADMINISTRATOR
    long administrator = expect(200, send("QUERY", "/access/roles",
        "{\"where\":{\"field\":\"code\",\"op\":\"equals\",\"value\":\"ADMINISTRATOR\"}}", boss, BETA))
        .get("data").get(0).get("id").asLong();
    assertEquals(TestSeed.administratorRoleId(BETA), administrator); // BETA's, not ACME's
    assertRejected(409, "LAST_ACCESS_MANAGER", send("PATCH", "/access/roles/" + administrator,
        "{\"version\":0,\"isEnabled\":false}", boss, BETA));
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

    JsonNode screen = expect(200, send("GET", "/meta", null, manager, ACME)).get("screens").get(0);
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
    assertEquals("[]", expect(200, send("GET", "/meta", null, clerk, ACME)).get("screens").toString());
  }

  private static JsonNode metaResource(String token, String key) throws Exception {
    for (JsonNode r : expect(200, send("GET", "/meta", null, token, ACME)).get("resources")) {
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

    JsonNode data = expect(200, send("GET", "/access/permissions", null, manager, ACME)).get("data");
    List<String> names = new ArrayList<>();
    data.forEach(p -> names.add(p.get("name").asText()));
    assertTrue(names.containsAll(List.of("users.access.manage", "users.role.manage", PRODUCT_READ)), names.toString());
    assertFalse(data.get(0).get("description").asText().isBlank());
    assertRejected(403, "PERMISSION_DENIED", send("GET", "/access/permissions", null, clerk, ACME));
  }
}
