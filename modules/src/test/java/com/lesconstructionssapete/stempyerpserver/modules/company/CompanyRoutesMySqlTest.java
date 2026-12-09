package com.lesconstructionssapete.stempyerpserver.modules.company;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.security.AuthFilter;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * The company module (docs/ARCHITECTURE.md §25) against the real schema: the
 * company's own settings, exchange rates and their rules, and CompanyApi.
 *
 * Tests that change rows use their own currencies or dates, so they don't
 * depend on order.
 */
class CompanyRoutesMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String COMPANIES = "/company/companies";
  private static final String RATES = "/company/exchange-rates";
  private static final long CAD = 1, USD = 2, EUR = 3, GBP = 4, JPY = 5, CHF = 6;

  private static MySqlTestStack stack;
  private static String editor; // U1: every company permission in ACME (company 1)
  private static String reader; // U2: read only, ACME
  private static String other; // U3: every company permission in OTHER (company 2)

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(CompanyRoutesMySqlTest.class, AuthSettings.defaults(), CompanyRoutesMySqlTest::seed);
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    editor = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    other = stack.login("U3", PASSWORD);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(Statement st) throws SQLException {
    st.execute("""
        INSERT INTO companies (id, code, description, is_enabled, base_currency_code, default_language, version, time_zone, created_at, updated_at, country_code) VALUES
          (1, 'ACME', 'Acme inc.', TRUE, 'CAD', 'fr', 0, 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA'), (2, 'OTHER', NULL, TRUE, 'CAD', 'fr', 0, 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA')""");
    st.execute("""
        INSERT INTO currencies (id, code, name, is_enabled, version, created_at, updated_at) VALUES
          (1, 'CAD', 'Canadian dollar', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 'USD', 'US dollar', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (3, 'EUR', 'Euro', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (4, 'GBP', 'Pound', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (5, 'JPY', 'Yen', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (6, 'CHF', 'Franc', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'U1', 'Editor', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 1, 'U2', 'Reader', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (3, 2, 'U3', 'Other editor', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES (1, 1, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP()), (3, 2, TRUE, UTC_TIMESTAMP())");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (10, 'EDITOR', 'Editor', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (11, 'READER', 'Reader', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("""
        INSERT INTO role_permissions (role_id, permission) VALUES
          (10, 'company.settings.read'), (10, 'company.settings.update'),
          (10, 'company.exchangeRate.read'), (10, 'company.exchangeRate.create'),
          (10, 'company.exchangeRate.update'), (10, 'company.exchangeRate.delete'),
          (10, 'masterdata.product.read'), (10, 'audit.history.read'),
          (11, 'company.settings.read'), (11, 'company.exchangeRate.read')""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES (1, 1, 10, UTC_TIMESTAMP()), (2, 1, 11, UTC_TIMESTAMP()), (3, 2, 10, UTC_TIMESTAMP())");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
    return stack.send(method, path, body == null ? null : JsonMapperFactory.newObjectMapper().writeValueAsString(body),
        token);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static JsonNode rate(String token, long currencyId, String date, String rate) throws Exception {
    return ok(201, send("POST", RATES, Map.of("currencyId", currencyId, "startingDate", date, "rate", rate), token));
  }

  private static Map<String, String> fieldErrors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    Map<String, String> out = new HashMap<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.put(e.get("field").asText(), e.get("code").asText()));
    return out;
  }

  private static List<Long> ids(JsonNode page) {
    List<Long> out = new ArrayList<>();
    page.get("data").forEach(row -> out.add(row.get("id").asLong()));
    return out;
  }

  // ---- the company's settings ----

  @Test
  void eachCallerSeesOnlyTheirOwnCompany() throws Exception {
    assertEquals(List.of(1L), ids(ok(200, stack.send("QUERY", COMPANIES, "{}", reader))));
    assertEquals(List.of(2L), ids(ok(200, stack.send("QUERY", COMPANIES, "{}", other))));

    JsonNode acme = ok(200, send("GET", COMPANIES + "/1", null, reader));
    assertEquals("ACME", acme.get("code").asText());
    assertEquals("CAD", acme.get("baseCurrencyCode").asText());
    assertEquals("fr", acme.get("defaultLanguage").asText());
    assertEquals(404, send("GET", COMPANIES + "/2", null, reader).statusCode());
    assertEquals(404, send("PATCH", COMPANIES + "/2", Map.of("version", 0, "description", "x"), editor).statusCode());
  }

  @Test
  void onlyTheDescriptionAndTheLanguageChange() throws Exception {
    assertEquals(Map.of("code", "READ_ONLY", "baseCurrencyCode", "READ_ONLY", "isEnabled", "READ_ONLY"),
        fieldErrors(send("PATCH", COMPANIES + "/1",
            Map.of("version", 0, "code", "NEW", "baseCurrencyCode", "USD", "isEnabled", false), editor)));
    assertEquals(Map.of("defaultLanguage", "INVALID_FORMAT"),
        fieldErrors(send("PATCH", COMPANIES + "/1", Map.of("version", 0, "defaultLanguage", "de"), editor)));
    assertEquals(403, send("PATCH", COMPANIES + "/1", Map.of("version", 0, "description", "x"), reader).statusCode());
  }

  @Test
  void aNewDefaultLanguageIsUsedAtOnce() throws Exception {
    assertEquals("fr", ok(200, send("GET", "/auth/me", null, other)).get("language").asText());

    long version = ok(200, send("GET", COMPANIES + "/2", null, other)).get("version").asLong();
    JsonNode row = ok(200, send("PATCH", COMPANIES + "/2",
        Map.of("version", version, "description", "Other inc.", "defaultLanguage", "en"), other));
    assertEquals("Other inc.", row.get("description").asText());
    assertEquals(version + 1, row.get("version").asLong());
    assertEquals(3, row.get("updatedBy").asLong());

    assertEquals("en", ok(200, send("GET", "/auth/me", null, other)).get("language").asText()); // cache emptied
  }

  @Test
  void theTimeZoneIsARegionAndANewOneIsUsedAtOnce() throws Exception {
    JsonNode acme = ok(200, send("GET", COMPANIES + "/1", null, editor));
    assertEquals("America/Toronto", acme.get("timeZone").asText()); // the column's default
    long version = acme.get("version").asLong();
    for (String zone : new String[] { "-05:00", "EST", "Etc/GMT+5", "America/Nowhere" }) {
      assertEquals(Map.of("timeZone", "UNKNOWN_TIME_ZONE"),
          fieldErrors(send("PATCH", COMPANIES + "/1", Map.of("version", version, "timeZone", zone), editor)), zone);
    }

    ok(200, send("PATCH", COMPANIES + "/1", Map.of("version", version, "timeZone", "America/Vancouver"), editor));
    try {
      // the cache was emptied: the next request's zone and today are the company's new ones
      JsonNode me = ok(200, send("GET", "/auth/me", null, editor));
      assertEquals("America/Vancouver", me.get("timeZone").asText());
      assertEquals(java.time.LocalDate.now(java.time.ZoneId.of("America/Vancouver")).toString(),
          me.get("today").asText());
    } finally {
      ok(200, send("PATCH", COMPANIES + "/1", Map.of("version", version + 1, "timeZone", "America/Toronto"),
          editor));
    }
  }

  // ---- exchange rates ----

  @Test
  void aRateIsTheCompanysOwn() throws Exception {
    JsonNode row = rate(editor, USD, "2026-01-01", "1.3650");
    assertEquals("1.3650000000", row.get("rate").asText());
    assertEquals("2026-01-01", row.get("startingDate").asText());

    assertTrue(ids(ok(200, stack.send("QUERY", RATES, "{}", reader))).contains(row.get("id").asLong()));
    assertEquals(List.of(), ids(ok(200, stack.send("QUERY", RATES, "{}", other))));
    rate(other, USD, "2026-01-01", "1.4000"); // the same date in another company

    // the rate of a date: through the currency's code, latest starting on or before it
    JsonNode found = ok(200, stack.send("QUERY", RATES, """
        {"where": {"and": [{"field": "currency.code", "op": "equals", "value": "USD"},
                           {"field": "startingDate", "op": "lessThanOrEquals", "value": "2026-01-15"}]},
         "sort": [{"field": "startingDate", "dir": "desc"}], "page": {"limit": 1, "offset": 0}}""", reader));
    assertEquals(List.of(row.get("id").asLong()), ids(found));
  }

  @Test
  void oneRatePerCurrencyAndDateAndNeverTheBaseCurrency() throws Exception {
    rate(editor, EUR, "2026-02-01", "1.5");
    assertEquals(Map.of("startingDate", "RATE_EXISTS"), fieldErrors(send("POST", RATES,
        Map.of("currencyId", EUR, "startingDate", "2026-02-01", "rate", "1.6"), editor)));
    assertEquals(Map.of("currencyId", "BASE_CURRENCY"), fieldErrors(send("POST", RATES,
        Map.of("currencyId", CAD, "startingDate", "2026-02-01", "rate", "1"), editor)));
    assertEquals(Map.of("currencyId", "INVALID_REFERENCE"), fieldErrors(send("POST", RATES,
        Map.of("currencyId", 999, "startingDate", "2026-02-01", "rate", "1"), editor)));
  }

  @Test
  void aRateIsAboveZeroWithTenDecimalsAtMost() throws Exception {
    assertEquals(Map.of("rate", "TOO_SMALL"), fieldErrors(send("POST", RATES,
        Map.of("currencyId", CHF, "startingDate", "2026-03-01", "rate", "0"), editor)));
    assertEquals(Map.of("rate", "TOO_MANY_DECIMALS"), fieldErrors(send("POST", RATES,
        Map.of("currencyId", CHF, "startingDate", "2026-03-01", "rate", "1.00000000001"), editor)));
    assertEquals(Map.of("currencyId", "REQUIRED", "startingDate", "REQUIRED", "rate", "REQUIRED"),
        fieldErrors(send("POST", RATES, Map.of(), editor)));
  }

  @Test
  void aRateMovesToAFreeDateOnlyAndKeepsItsCurrency() throws Exception {
    rate(editor, GBP, "2026-04-01", "1.70");
    JsonNode second = rate(editor, GBP, "2026-05-01", "1.72");
    String path = RATES + "/" + second.get("id").asLong();

    assertEquals(Map.of("startingDate", "RATE_EXISTS"),
        fieldErrors(send("PATCH", path, Map.of("version", 0, "startingDate", "2026-04-01"), editor)));
    JsonNode changed = ok(200, send("PATCH", path, Map.of("version", 0, "rate", "1.73"), editor)); // same date: itself
    assertEquals("1.7300000000", changed.get("rate").asText());
    assertEquals(422, send("PATCH", path, Map.of("version", 1, "currencyId", EUR), editor).statusCode());
  }

  @Test
  void aDeletedRateCanBeEnteredAgain() throws Exception {
    JsonNode wrong = rate(editor, JPY, "2026-06-01", "0.9");
    assertEquals(204, send("DELETE", RATES + "/" + wrong.get("id").asLong() + "?version=0", null, editor).statusCode());
    rate(editor, JPY, "2026-06-01", "0.0091");
  }

  @Test
  void readersCanOnlyRead() throws Exception {
    assertEquals(403, send("POST", RATES, Map.of("currencyId", USD, "startingDate", "2030-01-01", "rate", "1"),
        reader).statusCode());
  }

  // ---- CompanyApi ----

  @Test
  void theApiUsesTheLatestRateStartingOnOrBeforeTheDate() throws Exception {
    // company 2's own USD rates, so other tests' company 1 rates don't matter
    rate(other, USD, "2026-07-01", "1.30");
    rate(other, USD, "2026-08-01", "1.40");
    CompanyApi api = stack.services().get(CompanyApi.class);

    stack.uowFactory().executeReadOnly(uow -> {
      java.util.Currency usd = Money.currency("USD");
      assertEquals(Money.currency("CAD"), api.baseCurrency(uow, 2));
      assertEquals(0, new BigDecimal("1.30").compareTo(api.exchangeRate(uow, 2, usd, LocalDate.of(2026, 7, 31))));
      assertEquals(0, new BigDecimal("1.40").compareTo(api.exchangeRate(uow, 2, usd, LocalDate.of(2026, 8, 1))));
      assertEquals(BigDecimal.ONE, api.exchangeRate(uow, 2, Money.currency("CAD"), LocalDate.of(2000, 1, 1)));
      assertEquals(Money.of("140.00", "CAD"),
          api.toBaseCurrency(uow, 2, Money.of("100.00", "USD"), LocalDate.of(2026, 9, 1)).rounded());
      assertEquals(Money.of("5.00", "CAD"), api.toBaseCurrency(uow, 2, Money.of("5.00", "CAD"), LocalDate.of(2026, 9, 1)));

      ConflictException none = assertThrows(ConflictException.class,
          () -> api.exchangeRate(uow, 2, Money.currency("EUR"), LocalDate.of(2026, 9, 1)));
      assertEquals("EXCHANGE_RATE_NOT_FOUND", none.code());
      return null;
    });
  }

  // ---- print settings and logo (docs/ARCHITECTURE.md §29.4) ----
  // On OTHER (company 2, U3), so ACME's row and version stay as the tests above expect.

  private static final String OTHER = COMPANIES + "/2";
  private static final String LOGO = OTHER + "/logo";

  private static byte[] image(String format, int width, int height) throws Exception {
    BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
    img.setRGB(0, 0, 0x1E5AA0);
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    assertTrue(ImageIO.write(img, format, out));
    return out.toByteArray();
  }

  private static HttpResponse<byte[]> upload(String path, String contentType, byte[] body, String token)
      throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(stack.uri(path)).header(AuthFilter.HEADER, "Bearer " + token)
        .method("PUT", HttpRequest.BodyPublishers.ofByteArray(body));
    if (contentType != null) {
      b.header("Content-Type", contentType);
    }
    return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
  }

  private static HttpResponse<byte[]> getBytes(String path, String token) throws Exception {
    return HttpClient.newHttpClient().send(HttpRequest.newBuilder(stack.uri(path))
        .header(AuthFilter.HEADER, "Bearer " + token).GET().build(), HttpResponse.BodyHandlers.ofByteArray());
  }

  private static String errorCode(HttpResponse<byte[]> r) throws Exception {
    assertEquals(422, r.statusCode(), new String(r.body()));
    JsonNode e = JsonMapperFactory.newObjectMapper().readTree(r.body()).get("errors").get(0);
    return e.get("field").asText() + ":" + e.get("code").asText();
  }

  @Test
  void thePrintSettingsAreKeptAndPrintedOnPages() throws Exception {
    long version = ok(200, send("GET", OTHER, null, other)).get("version").asLong();
    Map<String, Object> body = new HashMap<>();
    body.put("version", version);
    body.put("legalName", "Autre Compagnie inc.");
    body.put("addressLine1", "123, rue Principale");
    body.put("city", "Sherbrooke");
    body.put("provinceCode", "QC");
    body.put("postalCode", "J1H 1A1");
    body.put("phone", "819 555-0100");
    body.put("email", "compta@autre.example");
    body.put("gstNumber", "123456789 RT0001");
    body.put("qstNumber", "1234567890TQ0001");
    JsonNode saved = ok(200, send("PATCH", OTHER, body, other));
    assertEquals("Autre Compagnie inc.", saved.get("legalName").asText());
    assertEquals("CA", saved.get("countryCode").asText());

    CompanyHeaders.Header header = new UnitOfWorkFactory(stack.dataSource()).executeReadOnly(
        uow -> stack.services().get(CompanyHeaders.class).find(uow, 2L)).orElseThrow();
    assertEquals("Autre Compagnie inc.", header.name());
    assertEquals(List.of("123, rue Principale", "Sherbrooke QC J1H 1A1"), header.addressLines());
    assertEquals("123456789 RT0001", header.gstNumber());
    assertEquals("1234567890TQ0001", header.qstNumber());

    JsonNode layout = ok(200, send("GET", "/meta", null, other)).get("resources");
    JsonNode company = null;
    for (JsonNode r : layout) {
      if (r.get("key").asText().equals("company")) {
        company = r.get("layout");
      }
    }
    assertTrue(company.get("sections").toString().contains("\"name\":\"print\""), company.toString());
    assertTrue(company.get("tabs").toString().contains("\"name\":\"logo\",\"label\":\"Logo\",\"custom\":true"),
        company.toString());
  }

  @Test
  void aCanadianAddressAndTheTaxNumbersAreChecked() throws Exception {
    long version = ok(200, send("GET", OTHER, null, other)).get("version").asLong();
    // the fields' own formats first...
    assertEquals(Map.of("gstNumber", "INVALID_FORMAT", "qstNumber", "INVALID_FORMAT"), fieldErrors(send("PATCH", OTHER,
        Map.of("version", version, "gstNumber", "RT0001", "qstNumber", "123456789 RT0001"), other)));
    // ...then a Canadian address's rules, as for customers
    assertEquals(Map.of("provinceCode", "UNKNOWN_PROVINCE", "postalCode", "INVALID_FORMAT"), fieldErrors(send("PATCH",
        OTHER, Map.of("version", version, "countryCode", "CA", "provinceCode", "ZZ", "postalCode", "12345"), other)));
    // another country's address is taken as typed
    assertEquals(200, send("PATCH", OTHER, Map.of("version", version, "countryCode", "FR", "provinceCode", "ZZ",
        "postalCode", "75001"), other).statusCode());
    long after = ok(200, send("GET", OTHER, null, other)).get("version").asLong();
    ok(200, send("PATCH", OTHER, Map.of("version", after, "countryCode", "CA", "provinceCode", "QC",
        "postalCode", "J1H 1A1"), other));
  }

  @Test
  void aLogoIsKeptShownAndRemoved() throws Exception {
    byte[] png = image("png", 240, 80);
    HttpResponse<byte[]> saved = upload(LOGO, "image/png", png, other);
    assertEquals(200, saved.statusCode(), new String(saved.body()));
    JsonNode summary = JsonMapperFactory.newObjectMapper().readTree(saved.body());
    assertEquals("image/png", summary.get("contentType").asText());
    assertEquals(240, summary.get("width").asInt());
    assertEquals(80, summary.get("height").asInt());

    HttpResponse<byte[]> got = getBytes(LOGO, other);
    assertEquals(200, got.statusCode());
    assertEquals("image/png", got.headers().firstValue("Content-Type").orElseThrow());
    assertTrue(java.util.Arrays.equals(png, got.body()));

    CompanyHeaders.Header header = new UnitOfWorkFactory(stack.dataSource()).executeReadOnly(
        uow -> stack.services().get(CompanyHeaders.class).find(uow, 2L)).orElseThrow();
    assertEquals("logo.png", header.logo().fileName());

    byte[] jpeg = image("jpg", 100, 50);
    assertEquals(200, upload(LOGO, "image/jpeg", jpeg, other).statusCode()); // replaces it
    JsonNode history = ok(200, send("GET", OTHER + "/history", null, other));
    assertTrue(history.toString().contains("image/png 240 x 80") && history.toString().contains("image/jpeg 100 x 50"),
        history.toString());

    assertEquals(204, send("DELETE", LOGO, null, other).statusCode());
    assertEquals(404, getBytes(LOGO, other).statusCode());
    assertEquals(404, send("DELETE", LOGO, null, other).statusCode());
  }

  @Test
  void onlyAReadablePngOrJpegOfAReasonableSizeIsTaken() throws Exception {
    byte[] png = image("png", 20, 20);
    assertEquals("logo:UNSUPPORTED_IMAGE", errorCode(upload(LOGO, "image/jpeg", png, other))); // not what it says
    assertEquals("logo:UNSUPPORTED_IMAGE", errorCode(upload(LOGO, "image/gif", png, other)));
    assertEquals("logo:UNSUPPORTED_IMAGE", errorCode(upload(LOGO, null, png, other)));
    byte[] broken = java.util.Arrays.copyOf(png, png.length / 2); // a PNG cut in half
    assertEquals("logo:INVALID_IMAGE", errorCode(upload(LOGO, "image/png", broken, other)));
    assertEquals("logo:INVALID_IMAGE", errorCode(upload(LOGO, "image/png", image("png", 4001, 1), other)));
    byte[] huge = java.util.Arrays.copyOf(png, CompanyLogoService.MAX_BYTES + 1);
    assertEquals("logo:IMAGE_TOO_LARGE", errorCode(upload(LOGO, "image/png", huge, other)));
    assertEquals("logo:REQUIRED", errorCode(upload(LOGO, "image/png", new byte[0], other)));
  }

  @Test
  void theLogoIsTheCompanysOwnAndChangingItNeedsUpdate() throws Exception {
    byte[] png = image("png", 10, 10);
    assertEquals(403, upload(COMPANIES + "/1/logo", "image/png", png, reader).statusCode());
    assertEquals(404, upload(LOGO, "image/png", png, editor).statusCode()); // OTHER's, from ACME
    assertEquals(404, getBytes(COMPANIES + "/x/logo", editor).statusCode());
    assertEquals(404, getBytes(COMPANIES + "/1/logo", reader).statusCode()); // ACME has none: LOGO_NOT_FOUND
  }
}
