package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;

/**
 * Multi-company access and permissions against the real schema: company
 * selection (X-Company-Id, default, only company), roles, all-permissions
 * roles, GRANT / DENY overrides, stale permission names, and role assignment
 * taking effect at once (cache invalidation). The permission cache uses its
 * production TTL here, so "at once" really tests invalidation.
 *
 * Uses the masterdata product / productCategory permissions.
 */
class AccessRoutesMySqlTest {

  private static final String PASSWORD = "correct horse battery";
  private static final String PRODUCT_READ = "masterdata.product.read";
  private static final String CATEGORY_READ = "masterdata.productCategory.read";

  private static MySqlTestStack stack;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(AccessRoutesMySqlTest.class, AuthSettings.defaults(), AccessRoutesMySqlTest::seed);
    for (String userNo : List.of("ADMIN", "MULTI", "STALE", "NOROLE", "MOVED", "NEWBIE")) {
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
   * user    default  member of (role)                       overrides
   * ADMIN   ACME     ACME (ADMINISTRATOR, all permissions)   DENY category read in ACME
   * MULTI   -        ACME (READER), BETA (CATALOG)
   * STALE   ACME     ACME (OLD: a permission no longer declared)  GRANT category read in ACME
   * NOROLE  ACME     ACME (no role; a DISABLED role)
   * MOVED   ACME     ACME (membership disabled), BETA
   * NEWBIE  -        DELTA (no role)
   * GAMMA is a disabled company.
   * </pre>
   */
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2, BETA = 3, GAMMA = 4, DELTA = 5;
  private static final long ADMIN = 2, MULTI = 3, STALE = 4, NOROLE = 5, MOVED = 6, NEWBIE = 7;

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME", "description", "Acme").company(BETA, "BETA", "description", "Beta")
        .company(GAMMA, "GAMMA", "description", "Gamma", "is_enabled", false)
        .company(DELTA, "DELTA", "description", "Delta");
    seed.user(ADMIN, "ADMIN", "Admin", ACME).user(MULTI, "MULTI", "Multi", null).user(STALE, "STALE", "Stale", ACME)
        .user(NOROLE, "NOROLE", "No role", ACME).user(MOVED, "MOVED", "Moved", ACME)
        .user(NEWBIE, "NEWBIE", "Newbie", null);
    seed.member(ADMIN, ACME).member(ADMIN, GAMMA).member(MULTI, ACME).member(MULTI, BETA).member(STALE, ACME)
        .member(NOROLE, ACME).member(MOVED, ACME, false).member(MOVED, BETA).member(NEWBIE, DELTA);
    // every company has its ADMINISTRATOR (all permissions): TestSeed.company()
    seed.role(ACME, 10, "READER", List.of(PRODUCT_READ), "name", "Reader")
        .role(BETA, 11, "CATALOG", List.of(PRODUCT_READ, CATEGORY_READ), "name", "Catalog")
        .role(ACME, 12, "OLD", List.of("masterdata.old.thing"), "name", "Old")
        .role(ACME, 13, "DISABLED", List.of(PRODUCT_READ), "name", "Disabled", "is_enabled", false);
    seed.administrator(ADMIN, ACME).assign(MULTI, ACME, 10).assign(MULTI, BETA, 11).assign(STALE, ACME, 12)
        .assign(NOROLE, ACME, 13);
    seed.override(ADMIN, ACME, CATEGORY_READ, "DENY").override(STALE, ACME, CATEGORY_READ, "GRANT");
    // product 1 (ACME) was created by MULTI, whose default company is none
    seed.insert("products", "id", 1, "company_id", ACME, "product_no", "P-A", "name", "Acme product",
        "unit_of_measure_id", 1, "sales_unit_id", 1, "price_unit_id", 1,
        "unit_amount", 1, "currency_id", 1, "product_category_id", 1, "created_by", MULTI,
        "updated_by", MULTI, "type", "INVENTORY", "tax_category_code", "STANDARD", "costing_method", "AVERAGE");
    seed.insert("products", "id", 2, "company_id", BETA, "product_no", "P-B", "name", "Beta product",
        "unit_of_measure_id", 1, "sales_unit_id", 1, "price_unit_id", 1,
        "unit_amount", 1, "currency_id", 1, "product_category_id", 1, "type", "INVENTORY",
        "tax_category_code", "STANDARD", "costing_method", "AVERAGE");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String token, Long company)
      throws Exception {
    return stack.send(method, path, method.equals("QUERY") ? "" : null, token, company);
  }

  private static JsonNode ok(HttpResponse<String> r) throws Exception {
    assertEquals(200, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static void assertRejected(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText());
  }

  private static List<String> permissions(JsonNode me) {
    List<String> out = new ArrayList<>();
    me.get("permissions").forEach(p -> out.add(p.asText()));
    return out;
  }

  // ---- roles and overrides ----

  @Test
  void administratorGetsEveryPermissionExceptADeniedOne() throws Exception {
    String token = stack.login("ADMIN", PASSWORD);

    // every declared permission (including ones added by later releases) but the
    // denied one
    List<String> granted = permissions(ok(send("GET", "/auth/me", token, null)));
    assertTrue(granted.contains(PRODUCT_READ) && granted.contains("masterdata.product.create"), granted.toString());
    assertTrue(!granted.contains(CATEGORY_READ), granted.toString());
    ok(send("QUERY", "/masterdata/products", token, null));
    assertRejected(403, "PERMISSION_DENIED", send("QUERY", "/masterdata/product-categories", token, null));
  }

  @Test
  void permissionsDependOnTheRequestsCompany() throws Exception {
    String token = stack.login("MULTI", PASSWORD);

    // ACME: READER
    assertEquals(List.of(PRODUCT_READ), permissions(ok(send("GET", "/auth/me", token, ACME))));
    assertRejected(403, "PERMISSION_DENIED", send("QUERY", "/masterdata/product-categories", token, ACME));
    // BETA: CATALOG, and only BETA's rows
    assertEquals(List.of(PRODUCT_READ, CATEGORY_READ), permissions(ok(send("GET", "/auth/me", token, BETA))));
    JsonNode beta = ok(send("QUERY", "/masterdata/products", token, BETA));
    assertEquals(1, beta.get("data").size());
    assertEquals("P-B", beta.get("data").get(0).get("productNo").asText());
  }

  @Test
  void grantOverrideAddsAndStaleNamesAreIgnored() throws Exception {
    String token = stack.login("STALE", PASSWORD);

    assertEquals(List.of(CATEGORY_READ), permissions(ok(send("GET", "/auth/me", token, null))));
  }

  @Test
  void noUsableRoleMeansNoPermission() throws Exception {
    String token = stack.login("NOROLE", PASSWORD); // its only role is disabled

    assertEquals(List.of(), permissions(ok(send("GET", "/auth/me", token, null))));
    assertRejected(403, "PERMISSION_DENIED", send("QUERY", "/masterdata/products", token, null));
  }

  // ---- company selection ----

  @Test
  void loginListsTheCompaniesAndTheDefault() throws Exception {
    JsonNode body = MySqlTestStack.json(stack.send("POST", "/auth/login",
        MySqlTestStack.loginBody("MULTI", PASSWORD), null));

    assertEquals(2, body.get("companies").size());
    assertEquals("ACME", body.get("companies").get(0).get("code").asText());
    assertEquals("BETA", body.get("companies").get(1).get("code").asText());
    assertTrue(body.get("defaultCompanyId").isNull());
  }

  @Test
  void severalCompaniesWithoutADefaultNeedTheHeaderButLogoutDoesnt() throws Exception {
    String token = stack.login("MULTI", PASSWORD);

    assertRejected(400, "COMPANY_REQUIRED", send("GET", "/auth/me", token, null));
    assertEquals(204, send("POST", "/auth/logout", token, null).statusCode());
  }

  @Test
  void companiesTheUserCantWorkInAre403() throws Exception {
    String token = stack.login("ADMIN", PASSWORD);

    assertRejected(403, "COMPANY_ACCESS_DENIED", send("GET", "/auth/me", token, BETA)); // not a member
    assertRejected(403, "COMPANY_ACCESS_DENIED", send("GET", "/auth/me", token, GAMMA)); // company disabled
    assertRejected(403, "COMPANY_ACCESS_DENIED", send("GET", "/auth/me", token, 99L)); // no such company
  }

  @Test
  void anUnusableDefaultFallsBackToTheOnlyCompany() throws Exception {
    String token = stack.login("MOVED", PASSWORD); // default ACME, but that membership is disabled

    assertEquals("BETA", ok(send("GET", "/auth/me", token, null)).get("company").get("code").asText());
    assertRejected(403, "COMPANY_ACCESS_DENIED", send("GET", "/auth/me", token, ACME));
  }

  @Test
  void createdByUserResolvesWhateverTheUsersDefaultCompany() throws Exception {
    String token = stack.login("ADMIN", PASSWORD);
    String body = "{\"where\":{\"field\":\"createdByUser.userNo\",\"op\":\"equals\",\"value\":\"MULTI\"}}";

    JsonNode page = ok(stack.send("QUERY", "/masterdata/products", body, token));
    assertEquals(1, page.get("data").size());
  }

  // ---- assign-role ----

  @Test
  void assignedRoleAppliesOnTheNextRequest() throws Exception {
    String token = stack.login("NEWBIE", PASSWORD);
    JsonNode before = ok(send("GET", "/auth/me", token, null)); // DELTA, its only company: now cached
    assertEquals("DELTA", before.get("company").get("code").asText());

    stack.users().assignRole("NEWBIE", "ACME", "READER");

    // the membership was added, ACME became the default, and the cache was cleared
    JsonNode after = ok(send("GET", "/auth/me", token, null));
    assertEquals("ACME", after.get("company").get("code").asText());
    assertEquals(List.of(PRODUCT_READ), permissions(after));
    ok(send("QUERY", "/masterdata/products", token, null));

    stack.users().assignRole("NEWBIE", "ACME", "READER"); // idempotent
  }

  @Test
  void assignRoleRejectsUnknownNames() {
    var e = assertThrows(ResourceNotFoundException.class, () -> stack.users().assignRole("NOBODY", "ACME", "READER"));
    assertEquals("USER_NOT_FOUND", e.code());
    e = assertThrows(ResourceNotFoundException.class, () -> stack.users().assignRole("ADMIN", "NOPE", "READER"));
    assertEquals("COMPANY_NOT_FOUND", e.code());
    e = assertThrows(ResourceNotFoundException.class, () -> stack.users().assignRole("ADMIN", "ACME", "NOPE"));
    assertEquals("ROLE_NOT_FOUND", e.code());
  }
}
