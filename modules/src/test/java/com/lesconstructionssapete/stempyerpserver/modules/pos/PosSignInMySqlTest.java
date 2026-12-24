package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesModule;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationController;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffModule;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;

/**
 * The POS sign-in (docs/ARCHITECTURE.md §37.6) against MySQL: a store
 * account's session, on a paired workstation of its store, opens a POS
 * session with an employee's staff ID and PIN. Each refusal; what a POS token
 * holds and where it works; when it ends; the two throttles.
 */
class PosSignInMySqlTest {

  /** A POS permission that isn't the sign-in's. */
  private static final String REFUND = "pos.test.refund";

  static final class RefundModule implements ERPModule {
    @Override
    public String name() {
      return "test-pos-refund";
    }

    @Override
    public void registerPermissions(PermissionRegistry permissions) {
      permissions.declare(REFUND, "Refund");
    }

    @Override
    public void registerEntities(EntityRegistry entityRegistry) {
    }
  }

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  private static final long ACME = 2, OTHER = 3;
  /** U1 admin; U2..U5 store accounts (U4 and U5 for the tests that take theirs away); U6 head office. */
  private static final long U1 = 2, U2 = 3, U3 = 4, U4 = 5, U5 = 6, U6 = 7;
  /** What the STORE user role gives in the back office. */
  private static final String BACK_OFFICE = "devices.storeAccount.read";
  private static final String ACCOUNTS = DevicesModule.STORE_ACCOUNTS_PATH;
  private static final String WORKSTATIONS = WorkstationController.PATH;
  private static final String EMPLOYEES = StaffModule.EMPLOYEES_PATH;
  private static final String ROLES = StaffModule.POS_ROLES_PATH;

  private static MySqlTestStack stack;
  private static String admin;
  private static long store, store2, cashier;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    // permissions not cached: a membership changed in SQL counts at once
    stack = MySqlTestStack.start(PosSignInMySqlTest.class, new AuthSettings(Duration.ofHours(8), Duration.ofDays(7),
        5, Duration.ofMinutes(15), Duration.ZERO), PosSignInMySqlTest::seed, List.of(new RefundModule()));
    for (String u : List.of("U1", "STORE1", "STORE2", "STORE3", "STORE4", "HQ")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    store = stack.idOf("sites", ACME, "STORE");
    store2 = stack.idOf("sites", ACME, "STORE2");
    for (long u : List.of(U2, U4, U5)) {
      ok(201, send("POST", ACCOUNTS, "{\"userId\": %d, \"siteId\": %d}".formatted(u, store), admin));
    }
    ok(201, send("POST", ACCOUNTS, "{\"userId\": %d, \"siteId\": %d}".formatted(U3, store2), admin));
    cashier = posRole("CASHIER", "[\"" + PosService.SIGN_IN + "\"]");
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
    seed.user(U1, "U1", "Admin", ACME).user(U2, "STORE1", "Store 1", ACME).user(U3, "STORE2", "Store 2", ACME)
        .user(U4, "STORE3", "Store 3", ACME).user(U5, "STORE4", "Store 4", ACME).user(U6, "HQ", "Head office", ACME);
    seed.member(U1, ACME).member(U1, OTHER);
    for (long u : List.of(U2, U3, U4, U5, U6)) {
      seed.member(u, ACME);
    }
    seed.member(U2, OTHER);
    seed.role(ACME, 11, "STORE", List.of(BACK_OFFICE));
    seed.role(OTHER, 12, "STORE", List.of(BACK_OFFICE));
    seed.administrator(U1, ACME).administrator(U1, OTHER);
    for (long u : List.of(U2, U3, U4, U5, U6)) {
      seed.assign(u, ACME, 11);
    }
    seed.assign(U2, OTHER, 12);
    seed.store(ACME);
    seed.insert("sites", "company_id", ACME, "code", "STORE2", "name", "Second store", "kind", "STORE",
        "country_code", "CA");
  }

  // ---- signing in ----

  @Test
  void anEmployeeSignsInAtATillOfTheirStore() throws Exception {
    long id = employee("C-1", cashier, PIN);
    Till till = till(store);
    String account = stack.login("STORE1", PASSWORD);

    HttpResponse<String> r = signIn(account, till.key(), "c-1 ", PIN);
    JsonNode body = ok(200, r);
    assertEquals("no-store", r.headers().firstValue("Cache-Control").orElse(null));
    assertFalse(body.get("token").asText().isBlank());
    assertEquals(1800, body.get("idleTimeoutSeconds").asLong());
    assertEquals(id, body.get("employee").get("id").asLong());
    assertEquals("C-1", body.get("employee").get("employeeNo").asText());
    assertEquals("CASHIER", body.get("employee").get("posRole").get("code").asText());
    assertEquals(till.id(), body.get("workstation").get("id").asLong());
    assertEquals(till.code(), body.get("workstation").get("code").asText());
    assertEquals(store, body.get("store").get("id").asLong());
    assertEquals("STORE", body.get("store").get("code").asText());
    assertEquals(ACME, body.get("companyId").asLong());

    JsonNode history = ok(200, send("GET", EMPLOYEES + "/" + id + "/history", null, admin)).get("data");
    assertEquals("POS_SIGNED_IN", history.get(0).get("action").asText(), history.toString());
    assertTrue(history.get(0).get("changes").has("workstationId"), history.toString());
  }

  @Test
  void theSignInIsRefusedInOrder() throws Exception {
    employee("R-1", cashier, PIN);
    Till till = till(store);
    String account = stack.login("STORE1", PASSWORD);
    String pos = token(signIn(account, till.key(), "R-1", PIN));

    assertCode(403, "POS_SESSION", stack.send("POST", "/pos/sign-in", body("R-1", PIN), pos, ACME,
        Map.of(DeviceKeys.HEADER, till.key())));
    assertCode(403, "NOT_A_STORE_ACCOUNT", signIn(stack.login("HQ", PASSWORD), till.key(), "R-1", PIN));
    account = stack.login("STORE1", PASSWORD); // no one signed in with it: bound to no till
    assertCode(403, "DEVICE_NOT_PAIRED", signIn(account, null, "R-1", PIN));
    assertCode(403, "DEVICE_NOT_PAIRED", signIn(account, "not-a-key", "R-1", PIN));
    assertCode(403, "STORE_MISMATCH", signIn(account, till(null).key(), "R-1", PIN));
    assertCode(403, "STORE_MISMATCH", signIn(account, till(store2).key(), "R-1", PIN));
    assertCode(403, "STORE_MISMATCH", signIn(stack.login("STORE2", PASSWORD), till.key(), "R-1", PIN));
    assertEquals(List.of("pin:REQUIRED"), errors(signIn(account, till.key(), "R-1", null)));
  }

  @Test
  void nothingSaysWhichCredentialIsWrong() throws Exception {
    employee("W-1", cashier, PIN);
    long elsewhere = employee("W-2", cashier, PIN);
    sql("UPDATE employees SET home_site_id = ? WHERE id = ?", store2, elsewhere);
    employee("W-3", posRole("REFUNDS", "[\"" + REFUND + "\"]"), PIN);
    employee("W-4", posRole("NOTHING", "[]"), PIN);
    employee("W-5", null, PIN);
    employee("W-6", cashier, null);
    long disabled = employee("W-7", cashier, PIN);
    sql("UPDATE employees SET is_enabled = FALSE WHERE id = ?", disabled);
    Till till = till(store);
    String account = stack.login("STORE1", PASSWORD);

    assertCode(401, "INVALID_CREDENTIALS", signIn(account, till.key(), "W-1", "9999"), "a wrong PIN");
    assertCode(401, "INVALID_CREDENTIALS", signIn(account, till.key(), "W-2", PIN), "not at this store");
    assertCode(401, "INVALID_CREDENTIALS", signIn(account, till.key(), "W-3", PIN), "a role without the sign-in");
    assertCode(401, "INVALID_CREDENTIALS", signIn(account, till.key(), "W-4", PIN), "a role that gives nothing");
    assertCode(401, "INVALID_CREDENTIALS", signIn(account, till.key(), "W-5", PIN), "no POS role");
    assertCode(401, "INVALID_CREDENTIALS", signIn(account, till.key(), "W-6", PIN), "no PIN");
    assertCode(401, "INVALID_CREDENTIALS", signIn(account, till.key(), "W-7", PIN), "disabled");
    assertCode(401, "INVALID_CREDENTIALS", signIn(account, till.key(), "NOPE", PIN), "unknown");
    ok(200, signIn(account, till.key(), "W-1", PIN));
  }

  // ---- what a POS token holds, and where ----

  @Test
  void aPosTokenHoldsTheAccountsPermissionsAndTheEmployeesOnItsOwnComputer() throws Exception {
    employee("H-1", cashier, PIN);
    Till till = till(store);
    Till other = till(store);
    String account = stack.login("STORE1", PASSWORD);
    String pos = token(signIn(account, till.key(), "H-1", PIN));

    Set<String> held = permissions(ok(200, pos("GET", "/auth/me", pos, till.key())));
    assertEquals(Set.of(BACK_OFFICE, PosService.SIGN_IN), held);
    Set<String> accountHolds = permissions(ok(200, pos("GET", "/auth/me", account, till.key())));
    assertEquals(Set.of(BACK_OFFICE), accountHolds, "an account session never holds a POS permission");
    ok(200, pos("GET", "/meta", pos, till.key()));

    assertCode(403, "DEVICE_NOT_PAIRED", pos("GET", "/auth/me", pos, null));
    assertCode(403, "DEVICE_NOT_PAIRED", pos("GET", "/auth/me", pos, other.key()));
    assertCode(403, "COMPANY_ACCESS_DENIED", stack.send("GET", "/auth/me", null, pos, OTHER,
        Map.of(DeviceKeys.HEADER, till.key())));
    ok(200, stack.send("GET", "/auth/me", null, pos, null, Map.of(DeviceKeys.HEADER, till.key())));
    // the till disabled: its POS session ends
    sql("UPDATE workstations SET is_enabled = FALSE WHERE id = ?", till.id());
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()));
    assertEnded(pos);
  }

  @Test
  void aPosSessionCantChangeThePasswordAndSaysItsOwnIdleTimeout() throws Exception {
    employee("P-1", cashier, PIN);
    Till till = till(store);
    String pos = token(signIn(stack.login("STORE1", PASSWORD), till.key(), "P-1", PIN));
    assertCode(403, "POS_SESSION", pos("POST", "/auth/me/password", pos, till.key(),
        "{\"currentPassword\": \"" + PASSWORD + "\", \"newPassword\": \"another-password\"}"));
    assertEquals(1800, ok(200, pos("GET", "/auth/session", pos, till.key())).get("idleTimeoutSeconds").asLong());
  }

  // ---- when a POS session stops ----

  @Test
  void itStopsWhenTheEmployeeMayNoLongerSignInThere() throws Exception {
    Till till = till(store);
    String account = stack.login("STORE1", PASSWORD);

    long disabled = employee("E-1", cashier, PIN);
    String pos = token(signIn(account, till.key(), "E-1", PIN));
    sql("UPDATE employees SET is_enabled = FALSE WHERE id = ?", disabled);
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "employee disabled");
    assertEnded(pos);
    sql("UPDATE employees SET is_enabled = TRUE WHERE id = ?", disabled);
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "ended: enabling them again"
        + " doesn't bring it back");

    long ownRole = posRole("OWN", "[\"" + PosService.SIGN_IN + "\"]");
    employee("E-2", ownRole, PIN);
    pos = token(signIn(account, till.key(), "E-2", PIN));
    sql("UPDATE pos_roles SET is_enabled = FALSE WHERE id = ?", ownRole);
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "POS role disabled");

    long noRole = employee("E-3", cashier, PIN);
    pos = token(signIn(account, till.key(), "E-3", PIN));
    sql("UPDATE employees SET pos_role_id = NULL WHERE id = ?", noRole);
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "POS role taken away");

    long moved = employee("E-4", cashier, PIN);
    pos = token(signIn(account, till.key(), "E-4", PIN));
    sql("UPDATE employees SET home_site_id = ? WHERE id = ?", store2, moved);
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "no longer at that store");

    long lined = employee("E-5", cashier, PIN);
    sql("UPDATE employees SET home_site_id = ? WHERE id = ?", store2, lined);
    sql("INSERT INTO employee_sites (company_id, version, employee_id, site_id, is_enabled, created_at, created_by,"
        + " updated_at, updated_by, live_key) VALUES (?, 0, ?, ?, TRUE, UTC_TIMESTAMP(), ?, UTC_TIMESTAMP(), ?, 1)",
        ACME, lined, store, U1, U1);
    pos = token(signIn(account, till.key(), "E-5", PIN));
    ok(200, pos("GET", "/auth/me", pos, till.key()));
    sql("UPDATE employee_sites SET is_enabled = FALSE WHERE employee_id = ?", lined);
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "its store line disabled");
    sql("UPDATE employee_sites SET is_enabled = TRUE WHERE employee_id = ?", lined);
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "ended: the line enabled again"
        + " doesn't bring it back");

    employee("E-6", cashier, PIN);
    pos = token(signIn(account, till.key(), "E-6", PIN));
    sql("UPDATE workstations SET site_id = ? WHERE id = ?", store2, till.id());
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "the till moved to another store");
  }

  @Test
  void itStopsWhenTheAccountLosesItsStoreOrItsAccess() throws Exception {
    employee("A-1", cashier, PIN);
    Till till = till(store);

    String pos = token(signIn(stack.login("STORE3", PASSWORD), till.key(), "A-1", PIN));
    sql("UPDATE pos_store_accounts SET is_enabled = FALSE WHERE user_id = ?", U4);
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "store account disabled");

    pos = token(signIn(stack.login("STORE4", PASSWORD), till.key(), "A-1", PIN));
    sql("UPDATE user_companies SET is_enabled = FALSE WHERE user_id = ? AND company_id = ?", U5, ACME);
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "membership disabled");
    assertEnded(pos);
  }

  @Test
  void pairingOrUnpairingTheTillEndsItsPosSessions() throws Exception {
    employee("K-1", cashier, PIN);
    Till till = till(store);
    String account = stack.login("STORE1", PASSWORD);

    String pos = token(signIn(account, till.key(), "K-1", PIN));
    ok(200, send("POST", WORKSTATIONS + "/" + till.id() + "/unpair", null, admin));
    assertEnded(pos);
    assertEnded(account); // bound to this till (§37.8)
    assertCode(401, "SESSION_INVALID", send("GET", "/auth/session", null, account));

    // paired again (to another computer, say): no token from before follows it there
    String key = pair(till.id(), till.code());
    account = stack.login("STORE1", PASSWORD);
    String notOnATill = stack.login("STORE1", PASSWORD);
    pos = token(signIn(account, key, "K-1", PIN));
    String newKey = pair(till.id(), till.code());
    assertEnded(pos);
    assertEnded(account);
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, newKey));
    ok(200, send("GET", "/auth/me", null, notOnATill)); // no one signed in with it: an ordinary session
  }

  // ---- restoring a kept POS token ----

  @Test
  void aKeptPosTokenSaysWhoIsSignedInAndWhere() throws Exception {
    long id = employee("S-1", cashier, PIN);
    Till till = till(store);
    String account = stack.login("STORE1", PASSWORD);
    JsonNode signedIn = ok(200, signIn(account, till.key(), "S-1", PIN));
    String pos = signedIn.get("token").asText();

    JsonNode session = ok(200, pos("GET", "/pos/session", pos, till.key()));
    assertFalse(session.has("token"), "the token is never shown again");
    assertEquals(signedIn.get("expiresAt"), session.get("expiresAt"));
    assertEquals(1800, session.get("idleTimeoutSeconds").asLong());
    assertEquals(id, session.get("employee").get("id").asLong());
    assertEquals("S-1", session.get("employee").get("employeeNo").asText());
    assertEquals("CASHIER", session.get("employee").get("posRole").get("code").asText());
    assertEquals(till.id(), session.get("workstation").get("id").asLong());
    assertEquals(till.code(), session.get("workstation").get("code").asText());
    assertEquals(store, session.get("store").get("id").asLong());
    assertEquals("STORE", session.get("store").get("code").asText());
    assertEquals(ACME, session.get("companyId").asLong());

    assertCode(404, "NO_POS_SESSION", pos("GET", "/pos/session", account, till.key()));
    assertCode(403, "DEVICE_NOT_PAIRED", pos("GET", "/pos/session", pos, null));
  }

  @Test
  void itStopsWhenIdleAndNoLaterThanItsAccountSession() throws Exception {
    employee("I-1", cashier, PIN);
    Till till = till(store);

    String account = stack.login("STORE1", PASSWORD);
    String pos = token(signIn(account, till.key(), "I-1", PIN));
    sql("UPDATE user_sessions SET last_seen_at = UTC_TIMESTAMP() - INTERVAL 31 MINUTE WHERE id = ?", sessionId(pos));
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "idle past the POS timeout");
    ok(200, pos("GET", "/auth/me", account, till.key()));

    // using the POS keeps the account signed in
    pos = token(signIn(account, till.key(), "I-1", PIN));
    sql("UPDATE user_sessions SET last_seen_at = UTC_TIMESTAMP() - INTERVAL 2 HOUR WHERE id = ?", sessionId(account));
    sql("UPDATE user_sessions SET last_seen_at = UTC_TIMESTAMP() - INTERVAL 2 MINUTE WHERE id = ?", sessionId(pos));
    ok(200, pos("GET", "/auth/me", pos, till.key()));
    assertEquals(1L, count("SELECT COUNT(*) FROM user_sessions WHERE id = ?"
        + " AND last_seen_at > UTC_TIMESTAMP() - INTERVAL 1 MINUTE", sessionId(account)));

    // the account session doesn't idle out on a till; past its lifetime, both end
    sql("UPDATE user_sessions SET last_seen_at = UTC_TIMESTAMP() - INTERVAL 9 DAY WHERE id = ?", sessionId(account));
    ok(200, pos("GET", "/auth/me", pos, till.key()));

    account = stack.login("STORE1", PASSWORD);
    pos = token(signIn(account, till.key(), "I-1", PIN));
    sql("UPDATE user_sessions SET expires_at = UTC_TIMESTAMP() - INTERVAL 1 SECOND WHERE id = ?", sessionId(account));
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "its account session expired");
  }

  @Test
  void itStopsAtSignOutAndWhenTheAccountLogsOut() throws Exception {
    employee("O-1", cashier, PIN);
    Till till = till(store);
    String account = stack.login("STORE1", PASSWORD);

    String pos = token(signIn(account, till.key(), "O-1", PIN));
    assertEquals(204, pos("POST", "/pos/sign-out", pos, till.key()).statusCode());
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "signed out");
    ok(200, pos("GET", "/auth/me", account, till.key()));

    pos = token(signIn(account, till.key(), "O-1", PIN));
    assertEquals(204, pos("POST", "/auth/logout", pos, till.key()).statusCode());
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "logged out of the POS");
    ok(200, pos("GET", "/auth/me", account, till.key()));

    // the account's sign-out ends its POS session, and keeps the account
    pos = token(signIn(account, till.key(), "O-1", PIN));
    assertEquals(204, pos("POST", "/pos/sign-out", account, till.key()).statusCode());
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", pos, till.key()), "the account signed the POS out");
    ok(200, pos("GET", "/auth/me", account, till.key()));

    // a new sign-in replaces the one before ("switch cashier")
    String first = token(signIn(account, till.key(), "O-1", PIN));
    String second = token(signIn(account, till.key(), "O-1", PIN));
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", first, till.key()), "replaced");
    ok(200, pos("GET", "/auth/me", second, till.key()));

    // the account logs out: its POS session ends with it
    assertEquals(204, send("POST", "/auth/logout", null, account).statusCode());
    assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", second, till.key()), "the account logged out");
  }

  @Test
  void deadSessionsGoAtTheNextLoginPosSessionsFirst() throws Exception {
    employee("D-1", cashier, PIN);
    Till till = till(store);
    String account = stack.login("STORE1", PASSWORD);
    String pos = token(signIn(account, till.key(), "D-1", PIN));
    long parent = sessionId(account), child = sessionId(pos);
    // long unused, a till's account session is kept, by the login's housekeeping and the job's
    sql("UPDATE user_sessions SET last_seen_at = UTC_TIMESTAMP() - INTERVAL 30 DAY WHERE id = ?", parent);
    stack.login("STORE1", PASSWORD);
    assertEquals(2L, count("SELECT COUNT(*) FROM user_sessions WHERE id IN (?, ?)", parent, child));
    // the account session past its lifetime: it and its POS session are dead, though the POS one was just used
    sql("UPDATE user_sessions SET expires_at = UTC_TIMESTAMP() - INTERVAL 1 SECOND WHERE id = ?", parent);
    stack.login("STORE1", PASSWORD);
    assertEquals(0L, count("SELECT COUNT(*) FROM user_sessions WHERE id IN (?, ?)", parent, child));
  }

  // ---- the store account's session on a till (§37.8) ----

  @Test
  void theFirstSignInBindsTheAccountsSessionToTheTillForNinetyDays() throws Exception {
    employee("B-1", cashier, PIN);
    Till till = till(store), other = till(store);
    String account = stack.login("STORE1", PASSWORD);

    // before anyone signs in: an ordinary session, from anywhere, which idles out; a wrong PIN changes nothing
    assertEquals(28800, ok(200, send("GET", "/auth/session", null, account)).get("idleTimeoutSeconds").asLong());
    assertCode(401, "INVALID_CREDENTIALS", signIn(account, till.key(), "B-1", "9999"));
    ok(200, send("GET", "/auth/me", null, account));

    JsonNode signedIn = ok(200, signIn(account, till.key(), "B-1", PIN));
    // at launch the client doesn't know its company, and so sends no key: it may still ask whose session this is
    JsonNode session = ok(200, stack.send("GET", "/auth/session", null, account, null, Map.of()));
    assertTrue(session.get("idleTimeoutSeconds").isNull(), session.toString());
    Instant ends = Instant.parse(session.get("expiresAt").asText());
    assertEquals(ends, Instant.parse(signedIn.get("expiresAt").asText()), "the POS session's too");
    long days = Duration.between(Instant.now(), ends.plusSeconds(60)).toDays();
    assertEquals(90, days);

    // the token alone is worth nothing elsewhere, and trying doesn't end it
    assertCode(403, "DEVICE_NOT_PAIRED", send("GET", "/auth/me", null, account));
    assertCode(403, "DEVICE_NOT_PAIRED", pos("GET", "/meta", account, other.key()));
    assertCode(403, "DEVICE_NOT_PAIRED", signIn(account, other.key(), "B-1", PIN));
    assertCode(403, "DEVICE_NOT_PAIRED", send("POST", "/auth/me/password", "{}", account));
    ok(200, pos("GET", "/auth/me", account, till.key()));
    // nor in another company, though the account works there too
    assertCode(403, "COMPANY_ACCESS_DENIED", stack.send("GET", "/auth/me", null, account, OTHER,
        Map.of(DeviceKeys.HEADER, till.key())));
    assertEquals(ACME, ok(200, stack.send("GET", "/auth/me", null, account, null,
        Map.of(DeviceKeys.HEADER, till.key()))).get("company").get("id").asLong());

    // the next cashier doesn't push the end back
    sql("UPDATE user_sessions SET expires_at = UTC_TIMESTAMP() + INTERVAL 3 DAY WHERE id = ?", sessionId(account));
    ok(200, signIn(account, till.key(), "B-1", PIN));
    assertEquals(1L, count("SELECT COUNT(*) FROM user_sessions WHERE id = ?"
        + " AND expires_at < UTC_TIMESTAMP() + INTERVAL 4 DAY", sessionId(account)));

    // the client signs out without a key too
    assertEquals(204, stack.send("POST", "/auth/logout", null, account, null, Map.of()).statusCode());
    assertEnded(account);
  }

  @Test
  void theTillsSessionEndsWithTheTillOrTheAccountsPlaceThere() throws Exception {
    employee("B-2", cashier, PIN);
    // each cause, and what undoes it: the session doesn't come back
    Till disabled = till(store), moved = till(store), left = till(store), out = till(store);
    record Cause(Till till, String sql, String undo, Object[] params) {
    }
    for (Cause c : List.of(
        new Cause(disabled, "UPDATE workstations SET is_enabled = FALSE WHERE id = ?",
            "UPDATE workstations SET is_enabled = TRUE WHERE id = ?", new Object[] {disabled.id()}),
        new Cause(moved, "UPDATE workstations SET site_id = " + store2 + " WHERE id = ?",
            "UPDATE workstations SET site_id = " + store + " WHERE id = ?", new Object[] {moved.id()}),
        new Cause(left, "UPDATE pos_store_accounts SET is_enabled = FALSE WHERE user_id = ?",
            "UPDATE pos_store_accounts SET is_enabled = TRUE WHERE user_id = ?", new Object[] {U2}),
        new Cause(out, "UPDATE user_companies SET is_enabled = FALSE WHERE user_id = ? AND company_id = ?",
            "UPDATE user_companies SET is_enabled = TRUE WHERE user_id = ? AND company_id = ?",
            new Object[] {U2, ACME}))) {
      String account = stack.login("STORE1", PASSWORD);
      String pos = token(signIn(account, c.till().key(), "B-2", PIN));
      sql(c.sql(), c.params());
      try {
        assertCode(401, "SESSION_INVALID", pos("GET", "/auth/session", account, c.till().key()), c.sql());
        assertEnded(account);
        assertEnded(pos);
      } finally {
        sql(c.undo(), c.params());
      }
      assertCode(401, "SESSION_INVALID", pos("GET", "/auth/me", account, c.till().key()), "undone: " + c.sql());
    }
  }

  // ---- throttles ----

  @Test
  void aTillLocksAfterTwentyFailuresWhoeverTheyWereFor() throws Exception {
    employee("T-1", cashier, PIN);
    Till till = till(store);
    String account = stack.login("STORE1", PASSWORD);
    for (int i = 0; i < PosModule.TILL_MAX_FAILURES; i++) {
      assertCode(401, "INVALID_CREDENTIALS", signIn(account, till.key(), "GUESS-" + i, PIN));
      if (i == 3) {
        ok(200, signIn(account, till.key(), "T-1", PIN)); // a success doesn't wipe the others' failures
      }
    }
    assertCode(429, "LOGIN_RATE_LIMITED", signIn(account, till.key(), "T-1", PIN));
    ok(200, signIn(stack.login("STORE1", PASSWORD), till(store).key(), "T-1", PIN)); // another till
  }

  @Test
  void aStaffIdLocksAfterFiveFailuresOnAnyTill() throws Exception {
    employee("T-2", cashier, PIN);
    String account = stack.login("STORE1", PASSWORD);
    Till first = till(store);
    for (int i = 0; i < AuthSettings.defaults().maxFailedLogins(); i++) {
      assertCode(401, "INVALID_CREDENTIALS", signIn(account, first.key(), "T-2", "9999"));
    }
    assertCode(429, "LOGIN_RATE_LIMITED", signIn(account, till(store).key(), "T-2", PIN));
  }

  // ---- helpers ----

  private record Till(long id, String code, String key) {
  }

  /** A paired, enabled workstation; siteId null: no store. */
  private static Till till(Long siteId) throws Exception {
    String code = "POS-WS-" + (++codes);
    JsonNode w = ok(201, send("POST", WORKSTATIONS, siteId == null ? "{\"code\": \"" + code + "\"}"
        : "{\"code\": \"%s\", \"siteId\": %d}".formatted(code, siteId), admin));
    long id = w.get("id").asLong();
    String key = ok(200, send("POST", WORKSTATIONS + "/" + id + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "win", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID(), code), admin)).get("deviceKey").asText();
    return new Till(id, code, key);
  }

  private static long posRole(String code, String permissions) throws Exception {
    return ok(201, send("POST", ROLES, "{\"code\": \"%s\", \"name\": \"%s\", \"permissions\": %s}"
        .formatted(code, code, permissions), admin)).get("id").asLong();
  }

  /** An employee of the first store; posRoleId and pin null: none. */
  private static long employee(String no, Long posRoleId, String pin) throws Exception {
    long id = ok(201, send("POST", EMPLOYEES, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %s}"""
        .formatted(no, no, store, posRoleId), admin)).get("id").asLong();
    if (pin != null) {
      ok(200, send("POST", EMPLOYEES + "/" + id + "/pin", "{\"pin\": \"" + pin + "\"}", admin));
    }
    return id;
  }

  /** Pairs the workstation again, as from another computer: its new key. */
  private static String pair(long id, String host) throws Exception {
    long version = ok(200, send("GET", WORKSTATIONS + "/" + id, null, admin)).get("version").asLong();
    return ok(200, send("POST", WORKSTATIONS + "/" + id + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "win", "clientVersion": "1.0"}"""
        .formatted(version, UUID.randomUUID(), host), admin)).get("deviceKey").asText();
  }

  /** The session's row is revoked, not only refused: undoing the cause won't bring it back. */
  private static void assertEnded(String pos) {
    assertEquals(1L, count("SELECT COUNT(*) FROM user_sessions WHERE token_hash = UNHEX(SHA2(?, 256))"
        + " AND revoked_at IS NOT NULL", pos), "the session is revoked");
  }

  private static String body(String employeeNo, String pin) {
    return pin == null ? "{\"employeeNo\": \"" + employeeNo + "\"}"
        : "{\"employeeNo\": \"" + employeeNo + "\", \"pin\": \"" + pin + "\"}";
  }

  /** POST /pos/sign-in with the account's token, in ACME; deviceKey null: no header. */
  private static HttpResponse<String> signIn(String account, String deviceKey, String employeeNo, String pin)
      throws Exception {
    Map<String, String> headers = new HashMap<>();
    if (deviceKey != null) {
      headers.put(DeviceKeys.HEADER, deviceKey);
    }
    return stack.send("POST", "/pos/sign-in", body(employeeNo, pin), account, ACME, headers);
  }

  private static String token(HttpResponse<String> signIn) throws Exception {
    return ok(200, signIn).get("token").asText();
  }

  /** A request with a POS token: its own company, from this computer (deviceKey null: none). */
  private static HttpResponse<String> pos(String method, String path, String token, String deviceKey)
      throws Exception {
    return pos(method, path, token, deviceKey, null);
  }

  private static HttpResponse<String> pos(String method, String path, String token, String deviceKey, String body)
      throws Exception {
    return stack.send(method, path, body, token, ACME,
        deviceKey == null ? Map.of() : Map.of(DeviceKeys.HEADER, deviceKey));
  }

  private static Set<String> permissions(JsonNode me) {
    Set<String> out = new java.util.TreeSet<>();
    me.get("permissions").forEach(p -> out.add(p.asText()));
    return out;
  }

  private static long sessionId(String token) {
    return count("SELECT id FROM user_sessions WHERE token_hash = UNHEX(SHA2(?, 256))", token);
  }

  private static void sql(String sql, Object... params) throws SQLException {
    try (var c = stack.dataSource().getConnection(); var ps = c.prepareStatement(sql)) {
      for (int i = 0; i < params.length; i++) {
        ps.setObject(i + 1, params[i]);
      }
      assertTrue(ps.executeUpdate() > 0, sql);
      if (!c.getAutoCommit()) {
        c.commit();
      }
    }
  }

  private static long count(String sql, Object... params) {
    try (var c = stack.dataSource().getConnection(); var ps = c.prepareStatement(sql)) {
      for (int i = 0; i < params.length; i++) {
        ps.setObject(i + 1, params[i]);
      }
      try (var rs = ps.executeQuery()) {
        assertTrue(rs.next(), sql);
        return rs.getLong(1);
      }
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token, ACME);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static void assertCode(int status, String code, HttpResponse<String> r) throws Exception {
    assertCode(status, code, r, code);
  }

  private static void assertCode(int status, String code, HttpResponse<String> r, String why) throws Exception {
    assertEquals(status, r.statusCode(), why + ": " + r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), why + ": " + r.body());
  }

  /** A 422's errors as "field:CODE". */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out;
  }
}
