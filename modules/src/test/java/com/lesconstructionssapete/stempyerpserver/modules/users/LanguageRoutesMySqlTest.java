package com.lesconstructionssapete.stempyerpserver.modules.users;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;

/**
 * The request's language (docs/ARCHITECTURE.md §23.5) against the real schema:
 * the user's own choice, else the company's default, in login, /auth/me,
 * /meta and translated errors; PATCH /auth/me to choose.
 */
class LanguageRoutesMySqlTest {

  private static final String PASSWORD = "correct horse battery";
  private static final long ACME = 2; // French (SYSTEM is 1)
  private static final long ENCO = 3; // English

  private static MySqlTestStack stack;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(LanguageRoutesMySqlTest.class, AuthSettings.defaults(),
        LanguageRoutesMySqlTest::seed);
    for (String userNo : new String[] { "U1", "U2", "U3", "U4" }) {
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

  private static final long U1 = 2, U2 = 3, U3 = 4, U4 = 5;

  private static void seed(Statement st) throws SQLException {
    TestSeed seed = TestSeed.on(st);
    seed.company(ACME, "ACME").company(ENCO, "ENCO", "default_language", "en");
    // U1: both companies, ACME by default. U2: ENCO only. U3: chose English. U4: changes theirs.
    seed.user(U1, "U1", "Both", ACME).user(U2, "U2", "English", ENCO).user(U3, "U3", "Own", ACME, "language", "en")
        .user(U4, "U4", "Changer", ACME);
    seed.member(U1, ACME).member(U1, ENCO).member(U2, ENCO).member(U3, ACME).member(U4, ACME).member(U4, ENCO);
    seed.role(ACME, 10, "READER", List.of("masterdata.product.read"));
    seed.role(ENCO, 110, "READER", List.of("masterdata.product.read"));
    seed.assign(U1, ACME, 10).assign(U1, ENCO, 110).assign(U2, ENCO, 110).assign(U3, ACME, 10).assign(U4, ACME, 10)
        .assign(U4, ENCO, 110);
  }

  private static JsonNode ok(HttpResponse<String> r) throws Exception {
    assertEquals(200, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static JsonNode login(String userNo) throws Exception {
    return ok(stack.send("POST", "/auth/login", MySqlTestStack.loginBody(userNo, PASSWORD), null));
  }

  private static String token(String userNo) throws Exception {
    return login(userNo).get("token").asText();
  }

  private static HttpResponse<String> patchMe(String token, String body, long company) throws Exception {
    return stack.send("PATCH", "/auth/me", body, token, company);
  }

  private static String meLanguage(String token, long company) throws Exception {
    return ok(stack.send("GET", "/auth/me", null, token, company)).get("language").asText();
  }

  @Test
  void loginAnswersInTheDefaultCompanysLanguageUnlessTheUserChose() throws Exception {
    assertEquals("fr", login("U1").get("language").asText());
    assertEquals("en", login("U2").get("language").asText());
    JsonNode own = login("U3");
    assertEquals("en", own.get("language").asText());
    assertEquals("en", own.get("user").get("language").asText());
    assertTrue(login("U1").get("user").get("language").isNull());
  }

  @Test
  void eachRequestFollowsItsCompany() throws Exception {
    String token = token("U1");

    assertEquals("fr", meLanguage(token, ACME));
    assertEquals("en", meLanguage(token, ENCO));
    assertEquals("Produits", productResource(token, ACME).get("label").asText());
    assertEquals("Products", productResource(token, ENCO).get("label").asText());
  }

  private static JsonNode productResource(String token, long company) throws Exception {
    JsonNode meta = ok(stack.send("GET", "/meta", null, token, company));
    for (JsonNode r : meta.get("resources")) {
      if (r.get("key").asText().equals("product")) {
        return r;
      }
    }
    throw new AssertionError("no product resource in " + meta);
  }

  @Test
  void aUsersOwnLanguageWinsInEveryCompanyAndCanBeCleared() throws Exception {
    String token = token("U4");

    JsonNode chosen = ok(patchMe(token, "{\"language\": \"en\"}", ACME));
    assertEquals("en", chosen.get("language").asText());
    assertEquals("en", chosen.get("user").get("language").asText());
    // the cache was cleared: the next request already sees it
    assertEquals("en", meLanguage(token, ACME));
    assertEquals("Products", productResource(token, ACME).get("label").asText());

    JsonNode cleared = ok(patchMe(token, "{\"language\": null}", ACME));
    assertEquals("fr", cleared.get("language").asText());
    assertEquals("en", meLanguage(token, ENCO));
    assertEquals(2, count("SELECT COUNT(*) FROM audit_log WHERE entity = 'user' AND entity_id = " + U4
        + " AND action = 'UPDATED'"));
  }

  @Test
  void theLanguageIsValidatedAndTheErrorsAreTranslated() throws Exception {
    String token = token("U1");

    JsonNode bad = MySqlTestStack.json(patchMe(token, "{\"language\": \"de\", \"name\": \"x\"}", ACME));
    JsonNode missing = MySqlTestStack.json(patchMe(token, "{}", ENCO));

    assertEquals("VALIDATION_FAILED", bad.get("code").asText());
    assertEquals("Données invalides", bad.get("title").asText());
    for (JsonNode e : bad.get("errors")) {
      if (e.get("field").asText().equals("language")) {
        assertEquals("INVALID_VALUE", e.get("code").asText());
        assertEquals("n'est pas une valeur permise", e.get("message").asText());
      } else {
        assertEquals("name", e.get("field").asText());
        assertEquals("UNKNOWN_FIELD", e.get("code").asText());
      }
    }
    // in ENCO, the same user reads English: the code's own message
    assertEquals("REQUIRED", missing.get("errors").get(0).get("code").asText());
    assertTrue(missing.get("errors").get(0).get("message").asText().startsWith("is required"));
  }

  @Test
  void aFailedLoginIsInTheDefaultLanguage() throws Exception {
    JsonNode r = MySqlTestStack.json(stack.send("POST", "/auth/login", MySqlTestStack.loginBody("U1", "wrong!"),
        null));

    assertEquals("INVALID_CREDENTIALS", r.get("code").asText());
    assertEquals("Numéro d'utilisateur ou mot de passe invalide", r.get("detail").asText());
  }

  private static long count(String sql) throws SQLException {
    try (Connection c = stack.dataSource().getConnection(); PreparedStatement ps = c.prepareStatement(sql);
        ResultSet rs = ps.executeQuery()) {
      rs.next();
      return rs.getLong(1);
    }
  }
}
