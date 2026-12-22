package com.lesconstructionssapete.stempyerpserver.modules;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Every route checks a permission (docs/ARCHITECTURE.md §16.4): each one the server
 * registers is called by a member who holds none, in a working company, and
 * must answer 403 before it looks anything up or reads the body. A route that
 * also serves the SYSTEM company is called there too, by a SYSTEM member who
 * holds none.
 *
 * The exceptions are in {@link #OPEN}, each with its reason. An entry for a
 * route that is no longer registered fails the test, so the list stays exact.
 */
class RoutePermissionsMySqlTest {

  /** Routes any caller reaches, as "METHOD path". */
  private static final Map<String, String> OPEN = Map.ofEntries(
      Map.entry("GET /health/live", "no session: the load balancer's probe"),
      Map.entry("GET /health/ready", "no session: the load balancer's probe"),
      Map.entry("POST /auth/login", "no session yet"),
      Map.entry("POST /auth/logout", "the caller's own session"),
      Map.entry("GET /auth/session", "the caller's own session"),
      Map.entry("GET /auth/me", "the caller's own account; lists the permissions they hold"),
      Map.entry("PATCH /auth/me", "the caller's own account"),
      Map.entry("POST /auth/me/password", "the caller's own password, the current one required"),
      Map.entry("GET /auth/me/preferences", "the caller's own preferences"),
      Map.entry("PUT /auth/me/preferences/{key}", "the caller's own preferences"),
      Map.entry("DELETE /auth/me/preferences/{key}", "the caller's own preferences"),
      Map.entry("GET /meta", "shows only what the caller's permissions reach"),
      Map.entry("GET /home", "shows only what the caller's permissions reach"),
      Map.entry("GET /devices/workstations/current", "the caller's own computer, found by its device key"),
      Map.entry("POST /devices/workstations/current/test-print",
          "the caller's own computer's test page, found by its device key; nothing recorded"),
      Map.entry("POST /pos/sign-in", "any account: the route checks the store account, the device and the PIN"),
      Map.entry("POST /pos/sign-out", "the caller's own POS sessions"),
      Map.entry("GET /pos/session", "the caller's own POS session"));

  /**
   * Bodies for the routes whose permission depends on the body: the
   * cross-company actions check users.access.manage in each company named
   * (ACME and BETA).
   */
  private static final Map<String, String> BODIES = Map.of(
      "POST /access/users/{id}/assign-role", "{\"role\": \"ADMINISTRATOR\", \"companies\": [2]}",
      "POST /access/users/{id}/copy-access", "{\"from\": 2, \"to\": [3]}");

  private static final String PASSWORD = "test-password";
  private static final long SYSTEM = SystemActor.COMPANY_ID;
  private static final long ACME = 2, BETA = 3;
  private static final long NOBODY = 2, SYSNOBODY = 3;
  private static final String NO_SUCH_ID = "999999";

  private static MySqlTestStack stack;
  private static String nobody; // an ACME member with no role and no override
  private static String sysNobody; // the same in SYSTEM

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(RoutePermissionsMySqlTest.class, AuthSettings.defaults(),
        RoutePermissionsMySqlTest::seed);
    for (String u : List.of("NOBODY", "SYSNOBODY")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    nobody = stack.login("NOBODY", PASSWORD);
    sysNobody = stack.login("SYSNOBODY", PASSWORD);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME").company(BETA, "BETA");
    seed.user(NOBODY, "NOBODY", "Nobody", ACME).user(SYSNOBODY, "SYSNOBODY", "System nobody", SYSTEM);
    seed.member(NOBODY, ACME).member(SYSNOBODY, SYSTEM);
  }

  @Test
  void everyRouteRefusesACallerWhoHoldsNothing() throws Exception {
    List<Routes.Route> routes = stack.routes();
    assertTrue(routes.size() > 300, "only " + routes.size() + " routes registered");
    List<String> open = new ArrayList<>();
    List<String> failures = new ArrayList<>();
    for (Routes.Route r : routes) {
      String key = r.method() + " " + r.path();
      if (OPEN.containsKey(key)) {
        open.add(key);
        continue;
      }
      probe(r, key, nobody, ACME, failures);
      if (r.systemCompany()) {
        probe(r, key, sysNobody, SYSTEM, failures);
      }
    }
    assertEquals(List.of(), failures, failures.size() + " routes answer a caller who holds nothing");

    Set<String> stale = new HashSet<>(OPEN.keySet());
    open.forEach(stale::remove);
    assertEquals(Set.of(), stale, "OPEN lists routes that are no longer registered");
  }

  /**
   * One call; any 403 passes (PERMISSION_DENIED, SYSTEM_COMPANY_REQUIRED,
   * CANNOT_MANAGE_COMPANY...), and so does GET {path}/new's 404 on a resource
   * that has no create permission at all: it serves nobody.
   */
  private static void probe(Routes.Route r, String key, String token, long company, List<String> failures)
      throws Exception {
    String path = r.path().replaceAll("\\{[^}]+}", NO_SUCH_ID);
    String body = BODIES.getOrDefault(key, r.method().equals("GET") || r.method().equals("DELETE") ? null : "{}");
    HttpResponse<String> res = stack.send(r.method(), path, body, token, company);
    if (res.statusCode() == 403) {
      return;
    }
    if (res.statusCode() == 404 && r.method().equals("GET") && r.path().endsWith("/new")) {
      return;
    }
    String answer = res.body().length() > 200 ? res.body().substring(0, 200) : res.body();
    failures.add(key + " in company " + company + ": " + res.statusCode() + " " + answer);
  }
}
