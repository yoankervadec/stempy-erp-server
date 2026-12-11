package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxLine;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxRequest;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * The tax admin routes (docs/ARCHITECTURE.md §19.6) against MySQL, on the
 * ca-tax data each company starts with: what each resource lets change, the
 * rules the generic writes enforce (overlapping rules, a jurisdiction under
 * itself, a rate twice in a group, deletes of what is still used), and that
 * TaxApi calculates with what the routes wrote. Tests that change shared
 * data work on dates from 2030 or on rows they create, so they don't depend
 * on each other's order.
 */
class TaxAdminMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final long ACME = 2;
  private static final long U1 = 2, U2 = 3;
  private static final String JURISDICTIONS = "/tax/jurisdictions";
  private static final String CATEGORIES = "/tax/categories";
  private static final String RATES = "/tax/rates";
  private static final String GROUPS = "/tax/groups";
  private static final String RULES = "/tax/rules";

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static TaxApi taxes;
  private static String admin; // U1: ADMINISTRATOR
  private static String reader; // U2: reads the tax data only
  private static long canada, quebec, standard, gst5, qst, qcGroup, caGroup;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(TaxAdminMySqlTest.class, AuthSettings.defaults(), TaxAdminMySqlTest::seed);
    for (String u : List.of("U1", "U2")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());
    taxes = stack.services().get(TaxApi.class);
    canada = stack.idOf("tax_jurisdictions", ACME, "CA");
    quebec = stack.idOf("tax_jurisdictions", ACME, "CA-QC");
    standard = stack.idOf("tax_categories", ACME, "STANDARD");
    gst5 = stack.idOf("tax_rates", ACME, "GST_5");
    qst = stack.idOf("tax_rates", ACME, "QST_9_975");
    qcGroup = stack.idOf("tax_groups", ACME, "QC_GST_QST");
    caGroup = stack.idOf("tax_groups", ACME, "CA_GST");
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME");
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Reader", ACME);
    seed.member(U1, ACME).member(U2, ACME);
    seed.role(ACME, 11, "TAX_READER", List.of("tax.jurisdiction.read", "tax.category.read", "tax.rate.read",
        "tax.group.read", "tax.rule.read"));
    seed.administrator(U1, ACME).assign(U2, ACME, 11);
  }

  // ---- jurisdictions and categories ----

  @Test
  void jurisdictionsAndCategoriesAreDisabledNeverDeleted() throws Exception {
    JsonNode category = ok(201, send("POST", CATEGORIES, "{\"code\": \"MEALS\", \"description\": \"Meals\"}"));
    String path = CATEGORIES + "/" + id(category);
    assertTrue(isCategory("MEALS"));
    // its code is kept by products and lines: never changed
    assertEquals(422, send("PATCH", path, "{\"version\": 0, \"code\": \"FOOD\"}").statusCode());
    ok(200, send("PATCH", path, "{\"version\": 0, \"isEnabled\": false}"));
    assertFalse(isCategory("MEALS"));
    // no delete route for either
    int category404 = send("DELETE", path + "?version=1", null).statusCode();
    int jurisdiction404 = send("DELETE", JURISDICTIONS + "/" + quebec + "?version=0", null).statusCode();
    assertEquals(List.of(404, 404), List.of(category404, jurisdiction404));
    assertEquals(List.of("code:ALREADY_EXISTS"), errors(send("POST", CATEGORIES, "{\"code\": \"MEALS\"}")));
    assertEquals(List.of("code:INVALID_FORMAT"), errors(send("POST", CATEGORIES, "{\"code\": \"meals\"}")));
  }

  @Test
  void aJurisdictionIsNeverUnderItself() throws Exception {
    long region = id(ok(201, send("POST", JURISDICTIONS,
        "{\"code\": \"CA-QC-MTL\", \"name\": \"Montreal\", \"parentId\": " + quebec + "}")));
    long district = id(ok(201, send("POST", JURISDICTIONS,
        "{\"code\": \"CA-QC-MTL-1\", \"name\": \"District 1\", \"parentId\": " + region + "}")));
    assertEquals(List.of("parentId:PARENT_CYCLE"), errors(send("PATCH", JURISDICTIONS + "/" + region,
        "{\"version\": 0, \"parentId\": " + region + "}")));
    assertEquals(List.of("parentId:PARENT_CYCLE"), errors(send("PATCH", JURISDICTIONS + "/" + region,
        "{\"version\": 0, \"parentId\": " + district + "}")));
    ok(200, send("PATCH", JURISDICTIONS + "/" + region, "{\"version\": 0, \"parentId\": " + canada + "}"));
  }

  // ---- rates ----

  @Test
  void aRateChangeIsANewRateAndTheOldOneIsClosed() throws Exception {
    // what a rate is stays as created
    String gstPath = RATES + "/" + gst5;
    JsonNode gst = ok(200, send("GET", gstPath, null));
    assertEquals(422, send("PATCH", gstPath, "{\"version\": %d, \"rate\": \"6\"}".formatted(version(gst)))
        .statusCode());
    assertEquals(422, send("PATCH", gstPath, "{\"version\": %d, \"validFromDate\": \"2020-01-01\"}"
        .formatted(version(gst))).statusCode());

    // Quebec raises the QST in 2030: a new rate in the same group, the old one closed the day before
    JsonNode raised = ok(201, send("POST", RATES, """
        {"code": "QST_10", "description": "QST 10 %%", "jurisdictionId": %d, "taxKind": "QST", "rate": "10",
         "recoverablePercent": "100", "calculationOrder": 1, "validFromDate": "2030-01-01"}""".formatted(quebec)));
    assertFalse(raised.get("isCompound").asBoolean());
    String qstPath = RATES + "/" + qst;
    assertEquals(List.of("validToDate:BEFORE_START"), errors(send("PATCH", qstPath,
        "{\"version\": 0, \"validToDate\": \"2000-01-01\"}")));
    ok(200, send("PATCH", qstPath, "{\"version\": 0, \"validToDate\": \"2029-12-31\"}"));
    JsonNode group = ok(200, send("GET", GROUPS + "/" + qcGroup, null));
    ok(200, send("PATCH", GROUPS + "/" + qcGroup, """
        {"version": %d, "lines": [%s, {"taxRateId": %d, "sortOrder": 2}]}"""
        .formatted(version(group), keptLines(group), id(raised))));

    assertEquals("9.975", qstPercent(LocalDate.of(2029, 12, 31)));
    assertEquals("10", qstPercent(LocalDate.of(2030, 1, 1)));
    // who changed what, as for every generic write
    assertTrue(ok(200, send("GET", qstPath + "/history", null)).get("data").size() > 0);
  }

  @Test
  void aRateInAGroupIsNotDeletedAndADeletedCodeIsFreeAgain() throws Exception {
    refused(409, "RECORD_LOCKED", send("DELETE", RATES + "/" + gst5 + "?version=" + version(ok(200,
        send("GET", RATES + "/" + gst5, null))), null));
    String body = """
        {"code": "TEST_1", "jurisdictionId": %d, "taxKind": "PST", "rate": "1", "recoverablePercent": "0",
         "validFromDate": "2031-01-01"}""".formatted(quebec);
    long first = id(ok(201, send("POST", RATES, body)));
    assertEquals(204, send("DELETE", RATES + "/" + first + "?version=0", null).statusCode());
    ok(201, send("POST", RATES, body));
  }

  // ---- groups ----

  @Test
  void aGroupHoldsEachRateOnceAndIsNotDeletedWhileARuleNamesIt() throws Exception {
    assertEquals(List.of("lines[1].taxRateId:DUPLICATE_RATE"), errors(send("POST", GROUPS, """
        {"code": "DUP", "lines": [{"taxRateId": %d}, {"taxRateId": %d}]}""".formatted(gst5, gst5))));
    JsonNode qc = ok(200, send("GET", GROUPS + "/" + qcGroup, null));
    refused(409, "RECORD_LOCKED", send("DELETE", GROUPS + "/" + qcGroup + "?version=" + version(qc), null));

    long unused = id(ok(201, send("POST", GROUPS, """
        {"code": "UNUSED", "lines": [{"taxRateId": %d}]}""".formatted(gst5))));
    assertEquals(204, send("DELETE", GROUPS + "/" + unused + "?version=0", null).statusCode());
  }

  // ---- rules ----

  @Test
  void rulesDoNotOverlapAndTheCalculationFollowsThem() throws Exception {
    long services = id(ok(201, send("POST", CATEGORIES, "{\"code\": \"SERVICES\"}")));
    String rule = """
        {"jurisdictionId": %d, "taxCategoryId": %d, "taxGroupId": %d, "validFromDate": "%s"%s}""";
    long first = id(ok(201, send("POST", RULES, rule.formatted(quebec, services, caGroup, "2020-01-01",
        ", \"validToDate\": \"2024-12-31\""))));
    assertEquals(List.of("validFromDate:OVERLAPPING_RULE"), errors(send("POST", RULES,
        rule.formatted(quebec, services, qcGroup, "2024-06-01", ""))));
    assertEquals(List.of("validToDate:BEFORE_START"), errors(send("POST", RULES,
        rule.formatted(quebec, services, qcGroup, "2026-01-01", ", \"validToDate\": \"2025-01-01\""))));
    long second = id(ok(201, send("POST", RULES, rule.formatted(quebec, services, qcGroup, "2025-01-01", ""))));
    // a rule doesn't overlap itself; the pair it is for never changes
    ok(200, send("PATCH", RULES + "/" + first, "{\"version\": 0, \"validFromDate\": \"2019-01-01\"}"));
    assertEquals(422, send("PATCH", RULES + "/" + first, "{\"version\": 1, \"taxCategoryId\": " + standard + "}")
        .statusCode());

    assertEquals(List.of("GST_5"), rateCodes(LocalDate.of(2024, 3, 1), "SERVICES"));
    assertEquals(List.of("GST_5", "QST_9_975"), rateCodes(LocalDate.of(2026, 3, 1), "SERVICES"));
    // a deleted rule no longer applies: no rule, an error rather than no tax
    assertEquals(204, send("DELETE", RULES + "/" + second + "?version=0", null).statusCode());
    assertThrows(ConflictException.class, () -> rateCodes(LocalDate.of(2026, 3, 1), "SERVICES"));
  }

  // ---- permissions ----

  @Test
  void readersCanOnlyRead() throws Exception {
    for (String path : List.of(JURISDICTIONS, CATEGORIES, RATES, GROUPS, RULES)) {
      assertEquals(200, stack.send("QUERY", path, "{}", reader).statusCode(), path);
    }
    assertEquals(403, stack.send("POST", CATEGORIES, "{\"code\": \"NOPE\"}", reader).statusCode());
    assertEquals(403, stack.send("PATCH", RATES + "/" + gst5, "{\"version\": 0, \"description\": \"x\"}", reader)
        .statusCode());
  }

  // ---- helpers ----

  private static boolean isCategory(String code) {
    return uow.executeReadOnly(u -> taxes.isCategory(u, ACME, code));
  }

  private static List<String> rateCodes(LocalDate date, String category) {
    var request = new TaxRequest(date, "CA-QC", Currency.getInstance("CAD"),
        List.of(new TaxLine("1", Money.of("100.00", "CAD"), category, null)));
    List<String> out = new ArrayList<>();
    uow.executeReadOnly(u -> taxes.calculate(u, ACME, request)).rates().forEach(r -> out.add(r.rate().code()));
    return out;
  }

  private static String qstPercent(LocalDate date) {
    var request = new TaxRequest(date, "CA-QC", Currency.getInstance("CAD"),
        List.of(new TaxLine("1", Money.of("100.00", "CAD"), "STANDARD", null)));
    return uow.executeReadOnly(u -> taxes.calculate(u, ACME, request)).rates().stream()
        .filter(r -> r.rate().kind() == TaxApi.TaxKind.QST).findFirst().orElseThrow()
        .rate().percent().stripTrailingZeros().toPlainString();
  }

  /** The stored lines of a group as a PATCH keeps them: each by its id. */
  private static String keptLines(JsonNode group) {
    List<String> out = new ArrayList<>();
    group.get("lines").forEach(l -> out.add("{\"id\": " + l.get("id").asLong() + "}"));
    return String.join(", ", out);
  }

  private static HttpResponse<String> send(String method, String path, String body) throws Exception {
    return stack.send(method, path, body, admin);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static void refused(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
  }

  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out;
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static long version(JsonNode row) {
    return row.get("version").asLong();
  }
}
