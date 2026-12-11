package com.lesconstructionssapete.stempyerpserver.platform.security;

import static org.junit.jupiter.api.Assertions.assertTrue;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.time.LocalDate;
import java.time.Instant;
import java.time.Clock;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionAuthenticator.Principal;
import com.lesconstructionssapete.stempyerpserver.platform.web.ErrorTranslator;
import com.lesconstructionssapete.stempyerpserver.platform.web.ExceptionMapper;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.WebServer;
import com.lesconstructionssapete.stempyerpserver.platform.web.WebServerConfig;

/**
 * The filter on a real server, with fakes: "good-token" is user 7, a member of
 * companies 42 (default, permission x.read) and 43 (no permissions);
 * "multi-token" is user 8, member of 42 and 43 with no usable default.
 * Both are members of the SYSTEM company (1) too, holding x.read, sys.read
 * there; only sys.read is a system module's.
 */
class AuthFilterTest {

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();
  private final AtomicBoolean handlerRan = new AtomicBoolean();
  /** 02:30 UTC on 6 December: still the evening of 5 December in Toronto (§23.15 C13). */
  private static final Clock EVENING = Clock.fixed(Instant.parse("2026-12-06T02:30:00Z"), ZoneOffset.UTC);
  private WebServer server;

  @BeforeEach
  @SuppressWarnings("unused")
  void start() {
    SessionAuthenticator sessions = token -> switch (token) {
      case "good-token" -> Optional.of(new Principal(7));
      case "multi-token" -> Optional.of(new Principal(8));
      case "dated-token" -> Optional.of(new Principal(9, LocalDate.of(2026, 11, 30)));
      default -> Optional.empty();
    };
    CompanyAccess access = new CompanyAccess() {
      @Override
      public Optional<Set<String>> permissions(long userId, long companyId) {
        return companyId == 42 ? Optional.of(Set.of("x.read"))
            : companyId == 43 ? Optional.of(Set.of())
            : companyId == SystemActor.COMPANY_ID ? Optional.of(Set.of("x.read", "sys.read"))
            : Optional.empty();
      }

      @Override
      public OptionalLong defaultCompany(long userId) {
        return userId == 7 || userId == 9 ? OptionalLong.of(42) : OptionalLong.empty();
      }

      @Override
      public Optional<Zones> zones(long userId, long companyId) {
        // user 9 chose Vancouver; the company is in Toronto
        return userId == 9 ? Optional.of(new Zones(ZoneId.of("America/Toronto"), ZoneId.of("America/Vancouver")))
            : Optional.empty();
      }
    };
    server = new WebServer(new WebServerConfig("127.0.0.1", 0),
        new ExceptionMapper(new ErrorTranslator()), new AuthFilter(sessions, access, EVENING, Set.of("sys.read"))::handle);
    server.start(routes -> {
      routes.get("/public", ctx -> {
        handlerRan.set(true);
        ctx.result("ok");
      });
      routes.get("/private", ctx -> {
        handlerRan.set(true);
        ctx.json(RequestContexts.require(ctx));
      });
      routes.get("/user-only", ctx -> ctx.result(Long.toString(RequestContexts.requireUserId(ctx))));
      routes.alsoInSystemCompany().get("/system", ctx -> ctx.json(RequestContexts.require(ctx)));
    });
  }

  @AfterEach
  @SuppressWarnings("unused")
  void stop() {
    server.stop();
  }

  private HttpResponse<String> get(String path, String authorization) throws Exception {
    return get(path, authorization, null);
  }

  private HttpResponse<String> get(String path, String authorization, String company) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
    if (authorization != null) {
      b.header(AuthFilter.HEADER, authorization);
    }
    if (company != null) {
      b.header(AuthFilter.COMPANY_HEADER, company);
    }
    return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static String code(HttpResponse<String> r) throws Exception {
    return JSON.readTree(r.body()).get("code").asText();
  }

  @Test
  void noHeaderLeavesPublicRoutesWorkingAndPrivateOnes401() throws Exception {
    assertEquals(200, get("/public", null).statusCode());
    HttpResponse<String> r = get("/private", null);
    assertEquals(401, r.statusCode());
    assertEquals("UNAUTHENTICATED", code(r));
  }

  @Test
  void validTokenBuildsTheRequestContext() throws Exception {
    HttpResponse<String> r = get("/private", "Bearer good-token");

    assertEquals(200, r.statusCode(), r.body());
    var body = JSON.readTree(r.body());
    assertEquals(7, body.get("userId").asLong());
    assertEquals(42, body.get("companyId").asLong()); // the default company
    assertEquals("x.read", body.get("permissions").get(0).asText());
  }

  // ---- time zones and the work date (§23.15 C13) ----

  @Test
  void todayIsTheCompanysDayAndTheSessionMayFixAWorkDate() throws Exception {
    var body = JSON.readTree(get("/private", "Bearer dated-token").body());

    assertEquals("America/Toronto", body.get("companyZone").asText());
    assertEquals("America/Vancouver", body.get("zone").asText());
    assertEquals("2026-12-05", body.get("today").asText()); // not UTC's 6 December
    assertEquals("2026-11-30", body.get("chosenWorkDate").asText());
  }

  @Test
  void withoutZonesTheRequestIsInUtcAndTheWorkDateIsToday() throws Exception {
    var body = JSON.readTree(get("/private", "Bearer good-token").body());

    assertEquals("Z", body.get("zone").asText());
    assertEquals("2026-12-06", body.get("today").asText());
    assertTrue(body.get("chosenWorkDate").isNull());
  }

  @Test
  void theWorkDateFollowsTodayUnlessChosen() {
    var rc = new RequestContext("r", 1, 2, Set.of(), Language.FR, ZoneOffset.UTC, ZoneOffset.UTC,
        LocalDate.of(2026, 12, 5), null);
    assertEquals(LocalDate.of(2026, 12, 5), rc.workDate());
    var dated = new RequestContext("r", 1, 2, Set.of(), Language.FR, ZoneOffset.UTC, ZoneOffset.UTC,
        LocalDate.of(2026, 12, 5), LocalDate.of(2026, 11, 30));
    assertEquals(LocalDate.of(2026, 11, 30), dated.workDate());
  }

  // ---- company selection ----

  @Test
  void companyHeaderSelectsTheCompanyAndItsPermissions() throws Exception {
    var body = JSON.readTree(get("/private", "Bearer good-token", "43").body());
    assertEquals(43, body.get("companyId").asLong());
    assertEquals(0, body.get("permissions").size());
  }

  @Test
  void companyTheUserIsNotAMemberOfIs403() throws Exception {
    HttpResponse<String> r = get("/private", "Bearer good-token", "99");
    assertEquals(403, r.statusCode());
    assertEquals("COMPANY_ACCESS_DENIED", code(r));
  }

  // ---- the SYSTEM company (§16.7) ----

  @Test
  void theSystemCompanyReachesOnlyTheRoutesThatServeIt() throws Exception {
    HttpResponse<String> r = get("/private", "Bearer good-token", "1");
    assertEquals(403, r.statusCode());
    assertEquals("SYSTEM_COMPANY", code(r));

    var body = JSON.readTree(get("/system", "Bearer good-token", "1").body());
    assertEquals(1, body.get("companyId").asLong());
    // holding only the system modules' permissions there
    assertEquals("[\"sys.read\"]", body.get("permissions").toString());

    // a working company on a system route: the usual company, the usual permissions
    var working = JSON.readTree(get("/system", "Bearer good-token", "42").body());
    assertEquals("[\"x.read\"]", working.get("permissions").toString());
  }

  @Test
  void malformedCompanyHeaderIs400() throws Exception {
    for (String header : new String[] { "abc", "0", "-1" }) {
      HttpResponse<String> r = get("/private", "Bearer good-token", header);
      assertEquals(400, r.statusCode(), header);
      assertEquals("INVALID_COMPANY_ID", code(r), header);
    }
  }

  @Test
  void severalCompaniesAndNoDefaultNeedTheHeader() throws Exception {
    HttpResponse<String> r = get("/private", "Bearer multi-token");
    assertEquals(400, r.statusCode());
    assertEquals("COMPANY_REQUIRED", code(r));

    assertEquals(200, get("/private", "Bearer multi-token", "43").statusCode());
  }

  @Test
  void routesThatDontNeedACompanyNeverResolveIt() throws Exception {
    // a bad company header only matters to routes that ask for the company
    assertEquals(200, get("/public", "Bearer good-token", "abc").statusCode());
    HttpResponse<String> r = get("/user-only", "Bearer multi-token");
    assertEquals(200, r.statusCode());
    assertEquals("8", r.body());
    assertEquals(401, get("/user-only", null).statusCode());
  }

  @Test
  void schemeIsCaseInsensitive() throws Exception {
    assertEquals(200, get("/private", "bearer good-token").statusCode());
  }

  @Test
  void invalidTokenIs401AndTheHandlerNeverRuns() throws Exception {
    HttpResponse<String> r = get("/public", "Bearer stale-token");

    assertEquals(401, r.statusCode());
    assertEquals("SESSION_INVALID", code(r));
    assertFalse(handlerRan.get());
  }

  @Test
  void nonBearerHeaderIs401() throws Exception {
    for (String header : new String[] { "Basic dTE6cHc=", "Bearer ", "good-token" }) {
      HttpResponse<String> r = get("/private", header);
      assertEquals(401, r.statusCode(), header);
      assertEquals("AUTH_HEADER_INVALID", code(r), header);
    }
  }
}
