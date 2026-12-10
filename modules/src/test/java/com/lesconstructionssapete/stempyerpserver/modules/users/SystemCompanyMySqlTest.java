package com.lesconstructionssapete.stempyerpserver.modules.users;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * The SYSTEM company in requests (FOUNDATION.md F7c): it reaches only the
 * modules that serve it (users and access, the install-wide schedules), holds
 * only their permissions there, and is never a working company by default.
 *
 * ROOT: member of SYSTEM only (its ADMINISTRATOR). MIXED: SYSTEM's and ACME's
 * ADMINISTRATOR, no default company. NEWBIE: no company yet.
 */
class SystemCompanyMySqlTest {

  private static final String PASSWORD = "correct horse battery";
  private static final long SYSTEM = SystemActor.COMPANY_ID;
  private static final long ACME = 2;
  private static final long ROOT = 2, MIXED = 3, NEWBIE = 4;
  private static final Set<String> SYSTEM_MODULES = Set.of("users", "system.scheduling");

  private static MySqlTestStack stack;
  private static String root;
  private static String mixed;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SystemCompanyMySqlTest.class, AuthSettings.defaults(), SystemCompanyMySqlTest::seed);
    for (String userNo : List.of("ROOT", "MIXED")) {
      stack.users().setPassword(userNo, PASSWORD.toCharArray());
    }
    root = stack.login("ROOT", PASSWORD);
    mixed = stack.login("MIXED", PASSWORD);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(Statement st) throws SQLException {
    TestSeed seed = TestSeed.on(st);
    seed.company(ACME, "ACME");
    seed.user(ROOT, "ROOT", "Root", SYSTEM).user(MIXED, "MIXED", "Mixed", null).user(NEWBIE, "NEWBIE", "New", null);
    seed.member(ROOT, SYSTEM).member(MIXED, SYSTEM).member(MIXED, ACME);
    // SYSTEM's ADMINISTRATOR is the one the V2 migration seeds, id 1
    seed.assign(ROOT, SYSTEM, 1).assign(MIXED, SYSTEM, 1).administrator(MIXED, ACME);
  }

  private static JsonNode expect(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return r.body().isEmpty() ? null : MySqlTestStack.json(r);
  }

  private static JsonNode login(String userNo) throws Exception {
    return expect(200, stack.send("POST", "/auth/login", MySqlTestStack.loginBody(userNo, PASSWORD), null));
  }

  @Test
  void theSystemCompanyIsMarkedAndNeverTheDefaultWorkingCompany() throws Exception {
    JsonNode onlySystem = login("ROOT");
    assertEquals(1, onlySystem.get("companies").size());
    assertTrue(onlySystem.get("companies").get(0).get("isSystem").asBoolean());
    assertEquals(SYSTEM, onlySystem.get("defaultCompanyId").asLong()); // their only company

    JsonNode both = login("MIXED");
    assertEquals(2, both.get("companies").size());
    for (JsonNode c : both.get("companies")) {
      assertEquals(c.get("id").asLong() == SYSTEM, c.get("isSystem").asBoolean(), c.toString());
    }
    assertEquals(ACME, both.get("defaultCompanyId").asLong()); // their only working company
    // so a request without X-Company-Id works in ACME
    expect(200, stack.send("QUERY", "/masterdata/customers", "{}", mixed));
  }

  @Test
  void joiningTheSystemCompanyNeverMakesItTheDefault() throws Exception {
    expect(200, stack.send("PUT", "/access/members/" + NEWBIE, "{\"roles\": [\"ADMINISTRATOR\"]}", root, SYSTEM));
    try (Connection c = stack.dataSource().getConnection(); Statement st = c.createStatement();
        ResultSet rs = st.executeQuery("SELECT default_company_id FROM users WHERE id = " + NEWBIE)) {
      assertTrue(rs.next());
      rs.getLong(1);
      assertTrue(rs.wasNull());
    }
  }

  @Test
  void aRequestInTheSystemCompanyReachesOnlyTheSystemModules() throws Exception {
    for (String token : List.of(root, mixed)) {
      HttpResponse<String> r = stack.send("QUERY", "/masterdata/customers", "{}", token, SYSTEM);
      assertEquals(403, r.statusCode(), r.body());
      assertEquals("SYSTEM_COMPANY", MySqlTestStack.json(r).get("code").asText());
      assertEquals(403, stack.send("GET", "/company/companies/" + SYSTEM, null, token, SYSTEM).statusCode());
    }
    // what it does serve
    expect(200, stack.send("GET", "/access/members", null, root, SYSTEM));
    expect(200, stack.send("QUERY", "/access/users", "{}", root, SYSTEM));
    expect(200, stack.send("QUERY", "/scheduler/schedules", "{}", root, SYSTEM));
    expect(200, stack.send("GET", "/auth/me", null, root, SYSTEM));
    // MIXED in ACME is unaffected
    expect(200, stack.send("QUERY", "/masterdata/customers", "{}", mixed, ACME));
  }

  @Test
  void metaInTheSystemCompanyShowsOnlyTheSystemModules() throws Exception {
    JsonNode meta = expect(200, stack.send("GET", "/meta", null, root, SYSTEM));
    Set<String> modules = new TreeSet<>();
    meta.get("resources").forEach(r -> modules.add(r.get("module").asText()));
    meta.get("menu").forEach(g -> modules.add(g.get("module").asText()));
    assertEquals(SYSTEM_MODULES, modules);
    meta.get("reports").forEach(r -> assertTrue(SYSTEM_MODULES.contains(r.get("module").asText()), r.toString()));

    // the same administrator in ACME sees the rest
    Set<String> inAcme = new TreeSet<>();
    expect(200, stack.send("GET", "/meta", null, mixed, ACME)).get("resources")
        .forEach(r -> inAcme.add(r.get("module").asText()));
    assertTrue(inAcme.contains("masterdata.customers"), inAcme.toString());
    assertFalse(expect(200, stack.send("GET", "/meta", null, mixed, SYSTEM)).toString()
        .contains("\"masterdata.customers\""));
  }
}
