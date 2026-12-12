package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.AuthFilter;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;

/**
 * Login, sessions and logout against the real MySQL schema. See
 * MySqlTestStack for the database setup; skipped when it is unavailable.
 *
 * Each test uses its own user where it changes state (disable, lockout,
 * password change), so tests don't depend on their order.
 */
class AuthRoutesMySqlTest {

  private static final String PASSWORD = "correct horse battery";
  private static final AuthSettings SETTINGS = AuthSettings.defaults(); // 8h idle, 7d max, 5 failures / 15 min

  private static MySqlTestStack stack;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(AuthRoutesMySqlTest.class, SETTINGS, AuthRoutesMySqlTest::seed);
    for (String userNo : new String[] { "U1", "U2", "U3", "U4", "U5", "U6", "U7", "U8", "U9", "U10", "U11", "U12" }) {
      stack.users().setPassword(userNo, PASSWORD.toCharArray());
    }
    sql("UPDATE user_credentials SET is_enabled = FALSE WHERE user_id = ?", U6);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2, CLOSED = 3, OTHER = 4;
  private static final long U1 = 2, U2 = 3, U3 = 4, U4 = 5, U5 = 6, U6 = 7, U7 = 8, U8 = 9, U9 = 10, U10 = 11, U11 = 12, U12 = 13;

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME", "description", "Acme Inc.")
        .company(CLOSED, "CLOSED", "description", "Closed Ltd.", "is_enabled", false)
        .company(OTHER, "OTHER", "description", "Other Co.");
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Disabled user", ACME, "is_enabled", false)
        .user(U3, "U3", "Disabled later", ACME).user(U4, "U4", "Lockout target", ACME)
        .user(U5, "U5", "Closed company user", CLOSED).user(U6, "U6", "Credential disabled", ACME)
        .user(U7, "U7", "Password changer", ACME).user(U8, "U8", "Changes own", ACME)
        .user(U9, "U9", "Mistypes own", ACME).user(U10, "U10", "Guesses own", ACME)
        .user(U11, "U11", "Old hash", ACME).user(U12, "U12", "Joins a company", ACME);
    seed.member(U1, ACME).member(U2, ACME).member(U3, ACME).member(U4, ACME).member(U5, CLOSED).member(U6, ACME)
        .member(U7, ACME).member(U8, ACME).member(U9, ACME).member(U10, ACME)
        .member(U11, ACME).member(U12, ACME).member(U12, OTHER, false);
    // U1 may read products in ACME
    seed.role(ACME, 10, "READER", List.of("masterdata.product.read"));
    seed.assign(U1, ACME, 10);
  }

  // ---- helpers ----

  private static HttpResponse<String> login(String userNo, String password) throws Exception {
    return stack.send("POST", "/auth/login", MySqlTestStack.loginBody(userNo, password), null);
  }

  private static HttpResponse<String> me(String token) throws Exception {
    return stack.send("GET", "/auth/me", null, token);
  }

  private static String code(HttpResponse<String> r) throws Exception {
    return MySqlTestStack.json(r).get("code").asText();
  }

  private static void assertRejected(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, code(r));
  }

  /**
   * Runs one statement; Instant parameters are bound as UTC, like the server
   * does.
   */
  private static int sql(String sql, Object... params) throws SQLException {
    try (Connection c = stack.dataSource().getConnection(); PreparedStatement ps = c.prepareStatement(sql)) {
      for (int i = 0; i < params.length; i++) {
        Object p = params[i];
        ps.setObject(i + 1, p instanceof Instant t ? OffsetDateTime.ofInstant(t, ZoneOffset.UTC) : p);
      }
      int n = ps.executeUpdate();
      c.commit();
      return n;
    }
  }

  /** The user's live credential: still one row after an upgrade. */
  private static String passwordHash(long userId) throws SQLException {
    try (Connection c = stack.dataSource().getConnection();
        PreparedStatement ps = c.prepareStatement(
            "SELECT password_hash FROM user_credentials WHERE user_id = ? AND deleted_at IS NULL")) {
      ps.setLong(1, userId);
      try (ResultSet rs = ps.executeQuery()) {
        assertTrue(rs.next());
        String hash = rs.getString(1);
        assertFalse(rs.next());
        return hash;
      }
    }
  }

  private static Instant lastSeen(String token) throws SQLException {
    try (Connection c = stack.dataSource().getConnection();
        PreparedStatement ps = c.prepareStatement("SELECT last_seen_at FROM user_sessions WHERE token_hash = ?")) {
      ps.setBytes(1, SessionTokens.hash(token));
      try (ResultSet rs = ps.executeQuery()) {
        rs.next();
        return rs.getObject(1, OffsetDateTime.class).toInstant();
      }
    }
  }

  // ---- login ----

  @Test
  void loginReturnsTokenProfileAndLifetime() throws Exception {
    Instant before = Instant.now().truncatedTo(ChronoUnit.SECONDS);
    HttpResponse<String> r = login("U1", PASSWORD);

    assertEquals(200, r.statusCode(), r.body());
    assertEquals("no-store", r.headers().firstValue("Cache-Control").orElseThrow());
    JsonNode body = MySqlTestStack.json(r);
    assertEquals(43, body.get("token").asText().length());
    assertEquals(SETTINGS.idleTimeout().toSeconds(), body.get("idleTimeoutSeconds").asLong());
    Instant expiresAt = Instant.parse(body.get("expiresAt").asText());
    assertTrue(!expiresAt.isBefore(before.plus(SETTINGS.maxLifetime())), "expiresAt " + expiresAt);
    JsonNode user = body.get("user");
    assertEquals(U1, user.get("id").asLong());
    assertEquals("U1", user.get("userNo").asText());
    assertEquals("Admin", user.get("name").asText());
    assertEquals(1, body.get("companies").size());
    assertEquals("ACME", body.get("companies").get(0).get("code").asText());
    assertEquals(ACME, body.get("defaultCompanyId").asLong());
  }

  @Test
  void onlyTheTokenHashIsStored() throws Exception {
    String token = stack.login("U1", PASSWORD);

    try (Connection c = stack.dataSource().getConnection();
        PreparedStatement ps = c.prepareStatement(
            "SELECT token_hash, client_ip FROM user_sessions WHERE token_hash = ?")) {
      ps.setBytes(1, SessionTokens.hash(token));
      try (ResultSet rs = ps.executeQuery()) {
        assertTrue(rs.next(), "session row stored under the token's hash");
        assertArrayEquals(SessionTokens.hash(token), rs.getBytes("token_hash"));
        assertEquals("127.0.0.1", rs.getString("client_ip"));
      }
    }
  }

  @Test
  void aHashWithAWeakerSettingIsUpgradedAtLogin() throws Exception {
    String weak = new PasswordHasher(500).hash(PASSWORD.toCharArray());
    assertEquals(1, sql("UPDATE user_credentials SET password_hash = ? WHERE user_id = ?", weak, U11));

    assertEquals(200, login("U11", PASSWORD).statusCode());

    String upgraded = passwordHash(U11);
    assertTrue(upgraded.startsWith("pbkdf2-sha256$1000$"), upgraded); // the test stack's setting
    assertTrue(MySqlTestStack.FAST_HASHER.verify(PASSWORD.toCharArray(), upgraded));
    assertEquals(200, login("U11", PASSWORD).statusCode());
    assertEquals(upgraded, passwordHash(U11), "a current hash is left alone");
  }

  @Test
  void userNoIsCaseInsensitive() throws Exception {
    assertEquals(200, login("u1", PASSWORD).statusCode());
  }

  @Test
  void wrongPasswordAndUnknownUserAreIndistinguishable() throws Exception {
    HttpResponse<String> wrong = login("U1", "not the password");
    HttpResponse<String> unknown = login("NOBODY", PASSWORD);

    assertRejected(401, "INVALID_CREDENTIALS", wrong);
    assertRejected(401, "INVALID_CREDENTIALS", unknown);
    assertEquals(MySqlTestStack.json(wrong).get("detail"), MySqlTestStack.json(unknown).get("detail"));
  }

  @Test
  void disabledAccountsCannotLogInEvenWithTheRightPassword() throws Exception {
    assertRejected(401, "INVALID_CREDENTIALS", login("U2", PASSWORD)); // user disabled
    assertRejected(401, "INVALID_CREDENTIALS", login("U5", PASSWORD)); // their only company is disabled
    assertRejected(401, "INVALID_CREDENTIALS", login("U6", PASSWORD)); // credential disabled
  }

  @Test
  void repeatedFailuresLockTheUserOutForThisClient() throws Exception {
    for (int i = 0; i < SETTINGS.maxFailedLogins(); i++) {
      assertRejected(401, "INVALID_CREDENTIALS", login("U4", "wrong " + i));
    }
    // locked: even the right password is refused until the window passes
    assertRejected(429, "LOGIN_RATE_LIMITED", login("U4", PASSWORD));
  }

  @Test
  void loginBodyIsValidated() throws Exception {
    HttpResponse<String> missing = stack.send("POST", "/auth/login", "{}", null);
    assertEquals(422, missing.statusCode(), missing.body());
    assertEquals(2, MySqlTestStack.json(missing).get("errors").size());

    assertEquals(400, stack.send("POST", "/auth/login", "{not json", null).statusCode());
    assertEquals(400, stack.send("POST", "/auth/login",
        "{\"userNo\":\"U1\",\"password\":\"x\",\"companyId\":1}", null).statusCode()); // unknown property
  }

  // ---- using the session ----

  @Test
  void meReturnsTheLoggedInUser() throws Exception {
    HttpResponse<String> r = me(stack.login("U1", PASSWORD));

    assertEquals(200, r.statusCode(), r.body());
    JsonNode body = MySqlTestStack.json(r);
    assertEquals("Admin", body.get("user").get("name").asText());
    assertEquals("ACME", body.get("company").get("code").asText());
    assertEquals("masterdata.product.read", body.get("permissions").get(0).asText());
    assertEquals(1, body.get("permissions").size());
  }

  @Test
  void protectedRoutesNeedAValidBearerToken() throws Exception {
    assertRejected(401, "UNAUTHENTICATED", stack.send("QUERY", "/masterdata/products", "", null));
    assertRejected(401, "SESSION_INVALID", stack.send("QUERY", "/masterdata/products", "", "not-a-real-token"));

    HttpResponse<String> basic = HttpClient.newHttpClient().send(
        HttpRequest.newBuilder(stack.uri("/auth/me")).header(AuthFilter.HEADER, "Basic dTE6cHc=").build(),
        HttpResponse.BodyHandlers.ofString());
    assertRejected(401, "AUTH_HEADER_INVALID", basic);

    String token = stack.login("U1", PASSWORD);
    assertEquals(200, stack.send("QUERY", "/masterdata/products", "", token).statusCode());
  }

  @Test
  void logoutEndsTheSession() throws Exception {
    String token = stack.login("U1", PASSWORD);

    assertEquals(204, stack.send("POST", "/auth/logout", null, token).statusCode());
    assertRejected(401, "SESSION_INVALID", me(token));
    assertRejected(401, "SESSION_INVALID", stack.send("POST", "/auth/logout", null, token));
  }

  // ---- session restore ----

  @Test
  void sessionAnswersAsLoginWithoutTheToken() throws Exception {
    JsonNode login = MySqlTestStack.json(login("U1", PASSWORD));
    String token = login.get("token").asText();

    HttpResponse<String> r = stack.send("GET", "/auth/session", null, token);

    assertEquals(200, r.statusCode(), r.body());
    JsonNode body = MySqlTestStack.json(r);
    assertFalse(body.has("token"));
    for (String field : new String[] { "expiresAt", "idleTimeoutSeconds", "user", "companies", "defaultCompanyId",
        "language" }) {
      assertEquals(login.get(field), body.get(field), field);
    }
  }

  @Test
  void sessionListsACompanyAddedSinceTheSignIn() throws Exception {
    String token = stack.login("U12", PASSWORD);
    assertEquals(1, MySqlTestStack.json(stack.send("GET", "/auth/session", null, token)).get("companies").size());

    sql("UPDATE user_companies SET is_enabled = TRUE WHERE user_id = ? AND company_id = ?", U12, OTHER);

    JsonNode companies = MySqlTestStack.json(stack.send("GET", "/auth/session", null, token)).get("companies");
    assertEquals(2, companies.size());
  }

  @Test
  void sessionNeedsALiveSession() throws Exception {
    assertRejected(401, "UNAUTHENTICATED", stack.send("GET", "/auth/session", null, null));
    String token = stack.login("U1", PASSWORD);
    stack.send("POST", "/auth/logout", null, token);
    assertRejected(401, "SESSION_INVALID", stack.send("GET", "/auth/session", null, token));
  }

  @Test
  void sessionsAreIndependent() throws Exception {
    String desktop = stack.login("U1", PASSWORD);
    String laptop = stack.login("U1", PASSWORD);

    stack.send("POST", "/auth/logout", null, desktop);

    assertEquals(200, me(laptop).statusCode());
  }

  // ---- expiry ----

  @Test
  void idleSessionExpires() throws Exception {
    String token = stack.login("U1", PASSWORD);
    Instant longAgo = Instant.now().minus(SETTINGS.idleTimeout()).minus(Duration.ofMinutes(1));
    sql("UPDATE user_sessions SET last_seen_at = ? WHERE token_hash = ?", longAgo, SessionTokens.hash(token));

    assertRejected(401, "SESSION_INVALID", me(token));
  }

  @Test
  void activityKeepsTheSessionAlive() throws Exception {
    String token = stack.login("U1", PASSWORD);
    Instant twoHoursAgo = Instant.now().minus(Duration.ofHours(2)).truncatedTo(ChronoUnit.SECONDS);
    sql("UPDATE user_sessions SET last_seen_at = ? WHERE token_hash = ?", twoHoursAgo, SessionTokens.hash(token));

    assertEquals(200, me(token).statusCode());
    assertTrue(lastSeen(token).isAfter(twoHoursAgo.plus(Duration.ofHours(1))), "last_seen_at refreshed");
  }

  @Test
  void sessionEndsAtItsMaximumLifetimeEvenIfUsed() throws Exception {
    String token = stack.login("U1", PASSWORD);
    sql("UPDATE user_sessions SET expires_at = ? WHERE token_hash = ?",
        Instant.now().minus(Duration.ofMinutes(1)), SessionTokens.hash(token));

    assertRejected(401, "SESSION_INVALID", me(token));
  }

  // ---- account changes take effect immediately ----

  @Test
  void disablingAUserEndsTheirSessionsAtOnce() throws Exception {
    String token = stack.login("U3", PASSWORD);
    assertEquals(200, me(token).statusCode());

    sql("UPDATE users SET is_enabled = FALSE WHERE id = ?", U3);

    assertRejected(401, "SESSION_INVALID", me(token));
  }

  @Test
  void changingThePasswordEndsSessionsAndReplacesTheOldPassword() throws Exception {
    String token = stack.login("U7", PASSWORD);

    stack.users().setPassword("U7", "a brand new password".toCharArray());

    assertRejected(401, "SESSION_INVALID", me(token));
    assertRejected(401, "INVALID_CREDENTIALS", login("U7", PASSWORD));
    assertEquals(200, login("U7", "a brand new password").statusCode());
  }

  // ---- UsersApi.setPassword ----

  @Test
  void setPasswordRejectsShortPasswordsAndUnknownUsers() {
    assertThrows(ValidationFailedException.class, () -> stack.users().setPassword("U1", "short".toCharArray()));
    assertThrows(ResourceNotFoundException.class,
        () -> stack.users().setPassword("NOBODY", "long enough password".toCharArray()));
  }

  // ---- POST /auth/me/password ----

  private static HttpResponse<String> changeOwn(String token, String current, String next) throws Exception {
    return stack.send("POST", "/auth/me/password",
        "{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\"}", token);
  }

  private static String fieldError(HttpResponse<String> r, String field) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    for (var e : MySqlTestStack.json(r).get("errors")) {
      if (e.get("field").asText().equals(field)) {
        return e.get("code").asText();
      }
    }
    return null;
  }

  @Test
  void changingYourOwnPasswordKeepsThisSessionAndEndsTheOthers() throws Exception {
    String here = stack.login("U8", PASSWORD);
    String elsewhere = stack.login("U8", PASSWORD);

    assertEquals(204, changeOwn(here, PASSWORD, "a brand new secret").statusCode());

    assertEquals(200, me(here).statusCode());
    assertRejected(401, "SESSION_INVALID", me(elsewhere));
    assertRejected(401, "INVALID_CREDENTIALS", login("U8", PASSWORD));
    assertEquals(200, login("U8", "a brand new secret").statusCode());
    try (Connection c = stack.dataSource().getConnection();
        PreparedStatement ps = c.prepareStatement(
            "SELECT created_by FROM audit_log WHERE entity = 'user' AND entity_id = " + U8
                + " AND action = 'PASSWORD_CHANGED'"
                + " ORDER BY id DESC LIMIT 1")) { // the setup's CLI set-password came first
      var rs = ps.executeQuery();
      assertTrue(rs.next(), "audited");
      assertEquals(U8, rs.getLong("created_by")); // the user changed it themselves
    }
  }

  @Test
  void theCurrentPasswordMustBeRightAndTheNewOneDifferent() throws Exception {
    String token = stack.login("U9", PASSWORD);

    assertEquals("WRONG_PASSWORD", fieldError(changeOwn(token, "not my password", "a brand new secret"),
        "currentPassword"));
    assertEquals("SAME_PASSWORD", fieldError(changeOwn(token, PASSWORD, PASSWORD), "newPassword"));
    assertEquals("INVALID_LENGTH", fieldError(changeOwn(token, PASSWORD, "short"), "newPassword"));
    assertEquals("UNKNOWN_FIELD", fieldError(stack.send("POST", "/auth/me/password",
        "{\"currentPassword\":\"x\",\"newPassword\":\"yyyyyyyy\",\"userNo\":\"U1\"}", token), "userNo"));
    assertEquals(401, stack.send("POST", "/auth/me/password", "{}", null).statusCode());
    // nothing changed
    assertEquals(200, login("U9", PASSWORD).statusCode());
  }

  @Test
  void guessingTheCurrentPasswordIsThrottled() throws Exception {
    String token = stack.login("U10", PASSWORD);
    for (int i = 0; i < SETTINGS.maxFailedLogins(); i++) {
      assertEquals("WRONG_PASSWORD", fieldError(changeOwn(token, "guess " + i, "a brand new secret"),
          "currentPassword"));
    }

    // locked out, even with the right password; the session itself is fine
    assertRejected(429, "LOGIN_RATE_LIMITED", changeOwn(token, PASSWORD, "a brand new secret"));
    assertEquals(200, me(token).statusCode());
  }
}
