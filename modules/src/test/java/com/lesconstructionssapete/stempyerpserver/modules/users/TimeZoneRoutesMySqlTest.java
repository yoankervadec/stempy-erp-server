package com.lesconstructionssapete.stempyerpserver.modules.users;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;

/**
 * Time zones and the work date (docs/ARCHITECTURE.md §23.15 C13) against the
 * real schema: the company's zone and today, the user's own zone (else the
 * company's), the session's work date; PATCH /auth/me to choose.
 */
class TimeZoneRoutesMySqlTest {

  private static final String PASSWORD = "correct horse battery";
  private static final long ACME = 1; // America/Toronto, the default
  private static final long WEST = 2; // America/Vancouver

  private static MySqlTestStack stack;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(TimeZoneRoutesMySqlTest.class, AuthSettings.defaults(),
        TimeZoneRoutesMySqlTest::seed);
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

  private static void seed(Statement st) throws SQLException {
    st.execute("INSERT INTO companies (id, code, is_enabled, version, base_currency_code, default_language, time_zone, created_at, updated_at, country_code) VALUES (1, 'ACME', TRUE, 0, 'CAD', 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA')");
    st.execute("INSERT INTO companies (id, code, is_enabled, time_zone, version, base_currency_code, default_language, created_at, updated_at, country_code) VALUES (2, 'WEST', TRUE, 'America/Vancouver', 0, 'CAD', 'fr', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA')");
    // U1: both companies. U2: chose Paris. U3: changes their zone. U4: changes their work date.
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, time_zone, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'U1', 'Both',    NULL, 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (2, 1, 'U2', 'Paris',   'Europe/Paris', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (3, 1, 'U3', 'Changer', NULL, 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (4, 1, 'U4', 'Dater',   NULL, 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("""
        INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES
          (1, 1, TRUE, UTC_TIMESTAMP()), (1, 2, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP()), (2, 2, TRUE, UTC_TIMESTAMP()), (3, 1, TRUE, UTC_TIMESTAMP()), (4, 1, TRUE, UTC_TIMESTAMP())""");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (10, 'READER', 'Reader', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("INSERT INTO role_permissions (role_id, permission) VALUES (10, 'masterdata.product.read')");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES
          (1, 1, 10, UTC_TIMESTAMP()), (1, 2, 10, UTC_TIMESTAMP()), (2, 1, 10, UTC_TIMESTAMP()), (2, 2, 10, UTC_TIMESTAMP()), (3, 1, 10, UTC_TIMESTAMP()), (4, 1, 10, UTC_TIMESTAMP())""");
  }

  private static JsonNode ok(HttpResponse<String> r) throws Exception {
    assertEquals(200, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static String token(String userNo) throws Exception {
    return ok(stack.send("POST", "/auth/login", MySqlTestStack.loginBody(userNo, PASSWORD), null)).get("token")
        .asText();
  }

  private static JsonNode me(String token, long company) throws Exception {
    return ok(stack.send("GET", "/auth/me", null, token, company));
  }

  private static HttpResponse<String> patchMe(String token, String body) throws Exception {
    return stack.send("PATCH", "/auth/me", body, token, ACME);
  }

  /** The company's today, read around the call so a test never straddles midnight unnoticed. */
  private static LocalDate today(String zone) {
    return LocalDate.now(ZoneId.of(zone));
  }

  @Test
  void meSaysTheZoneMomentsAreShownInTheCompanysTodayAndNoWorkDate() throws Exception {
    String token = token("U1");

    JsonNode acme = me(token, ACME);
    assertEquals("America/Toronto", acme.get("timeZone").asText());
    assertEquals(today("America/Toronto").toString(), acme.get("today").asText());
    assertTrue(acme.get("workDate").isNull());
    assertTrue(acme.get("user").get("timeZone").isNull());

    JsonNode west = me(token, WEST);
    assertEquals("America/Vancouver", west.get("timeZone").asText());
    assertEquals(today("America/Vancouver").toString(), west.get("today").asText());
  }

  @Test
  void aUsersOwnZoneShowsMomentsButTheDayStaysTheCompanys() throws Exception {
    String token = token("U2");

    JsonNode acme = me(token, ACME);
    assertEquals("Europe/Paris", acme.get("timeZone").asText());
    assertEquals("Europe/Paris", acme.get("user").get("timeZone").asText());
    // a document is dated on the company's day, wherever its user is
    assertEquals(today("America/Toronto").toString(), acme.get("today").asText());
    assertEquals("Europe/Paris", me(token, WEST).get("timeZone").asText());
  }

  @Test
  void aUserChoosesTheirZoneAndClearsItAudited() throws Exception {
    String token = token("U3");

    JsonNode chosen = ok(patchMe(token, "{\"timeZone\": \"America/Halifax\"}"));
    assertEquals("America/Halifax", chosen.get("timeZone").asText());
    assertEquals("America/Halifax", chosen.get("user").get("timeZone").asText());
    // the cache was cleared: the next request already sees it
    assertEquals("America/Halifax", me(token, ACME).get("timeZone").asText());

    JsonNode cleared = ok(patchMe(token, "{\"timeZone\": null}"));
    assertEquals("America/Toronto", cleared.get("timeZone").asText());
    assertTrue(cleared.get("user").get("timeZone").isNull());
    assertEquals(2, count("SELECT COUNT(*) FROM audit_log WHERE entity = 'user' AND entity_id = 3"
        + " AND action = 'UPDATED' AND changes LIKE '%timeZone%'"));
  }

  @Test
  void theWorkDateBelongsToTheSessionAndEndsWithIt() throws Exception {
    String first = token("U4");
    String second = token("U4");

    JsonNode set = ok(patchMe(first, "{\"workDate\": \"2026-11-30\"}"));
    assertEquals("2026-11-30", set.get("workDate").asText());
    assertEquals("2026-11-30", me(first, ACME).get("workDate").asText());
    // the user's other session keeps today; so does a new one after logging out
    assertTrue(me(second, ACME).get("workDate").isNull());
    assertEquals(204, stack.send("POST", "/auth/logout", null, first).statusCode());
    assertTrue(me(token("U4"), ACME).get("workDate").isNull());

    // back to today; several at once, all applied
    ok(patchMe(second, "{\"workDate\": \"2026-10-31\", \"timeZone\": \"America/Winnipeg\"}"));
    JsonNode both = me(second, ACME);
    assertEquals("2026-10-31", both.get("workDate").asText());
    assertEquals("America/Winnipeg", both.get("timeZone").asText());
    assertTrue(ok(patchMe(second, "{\"workDate\": null, \"timeZone\": null}")).get("workDate").isNull());
  }

  @Test
  void zonesAndDatesAreCheckedBeforeAnythingIsSavedInTheCallersLanguage() throws Exception {
    String token = token("U1");

    HttpResponse<String> bad = patchMe(token, """
        {"timeZone": "-05:00", "workDate": "2026-02-30", "language": "en"}""");
    assertEquals(422, bad.statusCode(), bad.body());
    Map<String, String> errors = new HashMap<>();
    Map<String, String> messages = new HashMap<>();
    for (JsonNode e : MySqlTestStack.json(bad).get("errors")) {
      errors.put(e.get("field").asText(), e.get("code").asText());
      messages.put(e.get("field").asText(), e.get("message").asText());
    }
    assertEquals(Map.of("timeZone", "UNKNOWN_TIME_ZONE", "workDate", "INVALID_VALUE"), errors);
    assertTrue(messages.get("timeZone").startsWith("n'est pas un fuseau horaire reconnu"), messages.toString());
    // the valid language in the same body wasn't saved
    assertEquals("fr", me(token, ACME).get("language").asText());

    assertEquals(422, patchMe(token, "{\"workDate\": 20261130}").statusCode());
    assertEquals(422, patchMe(token, "{\"timeZone\": \"EST\"}").statusCode());
    assertEquals(422, patchMe(token, "{}").statusCode());
  }

  private static long count(String sql) throws SQLException {
    try (Connection c = stack.dataSource().getConnection(); PreparedStatement ps = c.prepareStatement(sql);
        ResultSet rs = ps.executeQuery()) {
      rs.next();
      return rs.getLong(1);
    }
  }
}
