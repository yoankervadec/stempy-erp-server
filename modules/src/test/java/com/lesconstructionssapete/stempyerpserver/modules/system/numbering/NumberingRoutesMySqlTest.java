package com.lesconstructionssapete.stempyerpserver.modules.system.numbering;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentType;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentTypes;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.Mode;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.NumberRequest;

/**
 * The numbering admin API over HTTP: the numberSeries and
 * numberSeriesCounter resources (generic reads, hand-written writes),
 * permissions and company isolation, validation against document types,
 * defaults, versions, frozen patterns, counters, set-next and history.
 *
 * Users: U1 administrator of ACME (every permission), U2 numbering manager of
 * ACME (read + manage only), U3 numbering reader of ACME, U4 numbering manager
 * of OTHER, U5 member of ACME with no permission.
 */
class NumberingRoutesMySqlTest {

  private static final String PASSWORD = "correct horse battery";
  private static final long ACME = 1;
  private static final long OTHER = 2;

  private static final String ORDER = "test.order";
  private static final String INVOICE = "test.invoice";
  private static final String ORDER_PATTERN = "CO-{STORE_NO:3}{TERMINAL_NO:2}{SEQ:6}";

  /** Test document types, as a module would declare them. */
  static final class TestTypesModule implements ERPModule {
    @Override
    public String name() {
      return "test-numbering-types";
    }

    @Override
    public void registerEntities(EntityRegistry entityRegistry) {
    }

    @Override
    public void registerDocumentTypes(DocumentTypes types) {
      types.register(DocumentType.of(ORDER, "Test customer orders")
          .withParameters("STORE_NO", "TERMINAL_NO")
          .withDefaultSeries("CO", ORDER_PATTERN, Mode.GAPS_ALLOWED));
      types.register(DocumentType.of(INVOICE, "Test invoices")
          .gaplessRequired()
          .withDefaultSeries("INV", "INV-{SEQ:6}", Mode.GAPLESS));
    }
  }

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static DocumentNumbers numbers;
  private static String admin;
  private static String manager;
  private static String reader;
  private static String outsider;
  private static String nobody;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(NumberingRoutesMySqlTest.class, AuthSettings.defaults(),
        NumberingRoutesMySqlTest::seed, List.of(new TestTypesModule()));
    for (String userNo : new String[] { "U1", "U2", "U3", "U4", "U5" }) {
      stack.users().setPassword(userNo, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    manager = stack.login("U2", PASSWORD);
    reader = stack.login("U3", PASSWORD);
    outsider = stack.login("U4", PASSWORD);
    nobody = stack.login("U5", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());
    numbers = stack.services().get(DocumentNumbers.class);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  @BeforeEach
  @SuppressWarnings("unused")
  void noSeries() {
    uow.run(u -> {
      Jdbc.update(u, "DELETE FROM number_series_counters");
      Jdbc.update(u, "DELETE FROM number_series");
    });
  }

  private static void seed(Statement st) throws SQLException {
    st.execute("INSERT INTO companies (id, code, is_enabled, version, base_currency_code, default_language, time_zone, created_at, updated_at, country_code) VALUES (1, 'ACME', TRUE, 0, 'CAD', 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA'), (2, 'OTHER', TRUE, 0, 'CAD', 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA')");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'U1', 'Admin', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (2, 1, 'U2', 'Numbering manager', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (3, 1, 'U3', 'Numbering reader', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (4, 2, 'U4', 'Other manager', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (5, 1, 'U5', 'Nobody', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES (1, 1, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP()), (3, 1, TRUE, UTC_TIMESTAMP()), (4, 2, TRUE, UTC_TIMESTAMP()), (5, 1, TRUE, UTC_TIMESTAMP())");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (10, 'NUM_MANAGER', 'Manager', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (11, 'NUM_READER', 'Reader', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("""
        INSERT INTO role_permissions (role_id, permission) VALUES
          (10, 'numbering.series.read'), (10, 'numbering.series.manage'), (11, 'numbering.series.read')""");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at)
        SELECT 1, 1, id, UTC_TIMESTAMP() FROM roles WHERE code = 'ADMINISTRATOR'""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES (2, 1, 10, UTC_TIMESTAMP()), (3, 1, 11, UTC_TIMESTAMP()), (4, 2, 10, UTC_TIMESTAMP())");
  }

  // ---- helpers ----

  private static HttpResponse<String> call(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token, token.equals(outsider) ? OTHER : ACME);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static void rejected(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
  }

  /** field:code of every error of a 422. */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out.stream().sorted().toList();
  }

  private static JsonNode create(String body) throws Exception {
    return ok(201, call("POST", "/numbering/series", body, manager));
  }

  private static JsonNode createOrderSeries(String code, String pattern, String extra) throws Exception {
    return create("{\"documentType\":\"" + ORDER + "\",\"code\":\"" + code + "\",\"pattern\":\"" + pattern
        + "\",\"mode\":\"GAPS_ALLOWED\"" + extra + "}");
  }

  private static JsonNode get(long id) throws Exception {
    return ok(200, call("GET", "/numbering/series/" + id, null, reader));
  }

  /** The generic QUERY's rows; {@code where} null: every row. */
  private static JsonNode query(String path, String where, String token) throws Exception {
    return ok(200, call("QUERY", path, where == null ? "{}" : "{\"where\":" + where + "}", token)).get("data");
  }

  private static String whereEquals(String field, Object value) {
    String v = value instanceof String text ? "\"" + text + "\"" : String.valueOf(value);
    return "{\"and\":[{\"field\":\"" + field + "\",\"op\":\"equals\",\"value\":" + v + "}]}";
  }

  private static JsonNode counters(long id) throws Exception {
    return ok(200, call("GET", "/numbering/series/" + id + "/counters", null, reader));
  }

  private static JsonNode createInvoiceSeries(String code) throws Exception {
    return create("{\"documentType\":\"" + INVOICE + "\",\"code\":\"" + code
        + "\",\"pattern\":\"I{SEQ:4}\",\"mode\":\"GAPLESS\"}");
  }

  private static String issue(NumberRequest request) {
    return uow.execute(u -> numbers.next(u, request));
  }

  private static NumberRequest order(String store, String terminal) {
    return NumberRequest.of(ACME, ORDER).param("STORE_NO", store).param("TERMINAL_NO", terminal);
  }

  // ---- the resources in /meta (§23) ----

  private static JsonNode resource(String key, String token) throws Exception {
    for (JsonNode r : ok(200, call("GET", "/meta", null, token)).get("resources")) {
      if (r.get("key").asText().equals(key)) {
        return r;
      }
    }
    return null;
  }

  private static JsonNode field(JsonNode resource, String name) {
    for (JsonNode f : resource.get("fields")) {
      if (f.get("name").asText().equals(name)) {
        return f;
      }
    }
    throw new AssertionError("no field " + name);
  }

  private static String label(JsonNode field, String value) {
    for (JsonNode v : field.get("values")) {
      if (v.get("value").asText().equals(value)) {
        return v.get("label").asText();
      }
    }
    return null;
  }

  @Test
  void metaDescribesTheNumberSeriesResource() throws Exception {
    JsonNode series = resource("numberSeries", reader);
    assertNotNull(series);
    assertEquals("Séries de numéros", series.get("label").asText()); // ACME's language: French by default
    assertEquals("system.numbering", series.get("module").asText());
    assertEquals("/numbering/series", series.get("path").asText());
    assertEquals("{\"read\":true,\"create\":false,\"update\":false,\"delete\":false,\"history\":false,"
        + "\"print\":false}", series.get("can").toString());

    // documentType: an enum of every declared document type, the modules' and this test's own
    JsonNode documentType = field(series, "documentType");
    assertEquals("enum", documentType.get("type").asText());
    assertEquals("Factures de vente", label(documentType, "sales.invoice"));
    assertEquals("Écritures de journal", label(documentType, "gl.journal-entry"));
    assertEquals("Commandes clients d'essai", label(documentType, "test.order"));
    assertEquals("Sans trous", label(field(series, "mode"), "GAPLESS"));
    assertEquals("Code", field(series, "code").get("label").asText()); // the shared field.code

    JsonNode layout = series.get("layout");
    JsonNode counters = layout.get("collections").get(0);
    assertEquals("Compteurs", counters.get("label").asText());
    assertEquals("{\"resource\":\"numberSeriesCounter\",\"field\":\"seriesId\"}", counters.get("source").toString());
    assertEquals(0, series.get("actions").size()); // a reader may not

    JsonNode managed = resource("numberSeries", manager);
    assertEquals("setNext", managed.get("actions").get(0).get("name").asText());
    assertEquals("Prochain numéro", managed.get("actions").get(0).get("params").get(0).get("label").asText());
    assertTrue(managed.get("can").get("create").asBoolean());
    assertTrue(managed.get("can").get("delete").asBoolean());
    assertTrue(resource("numberSeries", admin).get("can").get("history").asBoolean());
    assertEquals("{\"create\":true,\"update\":false}", field(managed, "documentType").get("writable").toString());
    assertEquals("{\"create\":true,\"update\":true}", field(managed, "pattern").get("writable").toString());

    assertNotNull(resource("numberSeriesCounter", reader));
    assertNull(resource("numberSeries", nobody));
    for (JsonNode screen : ok(200, call("GET", "/meta", null, admin)).get("screens")) {
      assertFalse(screen.get("key").asText().equals("numberSeries"), "the screen is gone");
    }
  }

  @Test
  void eachSeriesSaysWhatTheCallerMayDoAndWhatIsLocked() throws Exception {
    JsonNode series = createOrderSeries("CO", ORDER_PATTERN, "");
    // the first series of a type is its default: not deletable; an order series has parameters: no setNext action
    assertEquals("{\"can\":{\"update\":true,\"delete\":false,\"print\":false},\"locked\":[],\"actions\":[]}",
        series.get("_meta").toString());
    assertTrue(createOrderSeries("CX", ORDER_PATTERN, "").get("_meta").get("can").get("delete").asBoolean());
    long id = series.get("id").asLong();
    assertEquals("{\"update\":false,\"delete\":false,\"print\":false}", get(id).get("_meta").get("can").toString());

    ok(200, call("POST", "/numbering/series/" + id + "/counters/set-next",
        "{\"params\":{\"STORE_NO\":\"12\",\"TERMINAL_NO\":3},\"nextNumber\":10}", manager));
    JsonNode used = ok(200, call("GET", "/numbering/series/" + id, null, manager));
    assertEquals("[\"mode\",\"pattern\",\"startValue\"]", used.get("_meta").get("locked").toString());
  }

  @Test
  void aNewSeriesStartsWithTheFieldsDefaults() throws Exception {
    JsonNode fresh = ok(200, call("GET", "/numbering/series/new", null, manager));
    assertEquals(1, fresh.get("startValue").asLong());
    assertFalse(fresh.get("isDefault").asBoolean());
    assertTrue(fresh.get("isEnabled").asBoolean());
  }

  // ---- document types ----

  @Test
  void documentTypes() throws Exception {
    JsonNode types = ok(200, call("GET", "/numbering/document-types", null, reader));
    JsonNode order = null;
    for (JsonNode t : types) {
      if (t.get("key").asText().equals(ORDER)) {
        order = t;
      }
    }
    assertTrue(order != null, types.toString());
    assertEquals("[\"STORE_NO\",\"TERMINAL_NO\"]", order.get("parameters").toString());
    assertFalse(order.get("gaplessRequired").asBoolean());
    assertEquals(ORDER_PATTERN, order.get("defaultSeries").get("pattern").asText());
    rejected(403, "PERMISSION_DENIED", call("GET", "/numbering/document-types", null, nobody));
  }

  // ---- create ----

  @Test
  void createTheFirstSeriesOfATypeMakesItTheDefault() throws Exception {
    HttpResponse<String> r = call("POST", "/numbering/series", """
        {"documentType":"test.order","code":"POS","description":"Stores","pattern":"P{STORE_NO:2}-{SEQ:5}",
         "mode":"gaps_allowed","startValue":100}""", manager);
    JsonNode s = ok(201, r);
    assertEquals("/numbering/series/" + s.get("id").asLong(), r.headers().firstValue("Location").orElseThrow());
    assertEquals("POS", s.get("code").asText());
    assertEquals("GAPS_ALLOWED", s.get("mode").asText());
    assertEquals(100, s.get("startValue").asLong());
    assertTrue(s.get("isDefault").asBoolean());
    assertTrue(s.get("isEnabled").asBoolean());
    assertEquals("[]", s.get("_meta").get("locked").toString()); // not used yet
    assertEquals(2, s.get("createdBy").asLong());
    // Numbers now come from it, not from the type's built-in CO.
    assertEquals("P07-00100", issue(order("7", "1")));
  }

  @Test
  void aSecondSeriesIsNotTheDefaultUnlessAsked() throws Exception {
    long first = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    JsonNode web = createOrderSeries("WEB", "WEB-{SEQ:5}", "");
    assertFalse(web.get("isDefault").asBoolean());
    assertTrue(get(first).get("isDefault").asBoolean());
  }

  @Test
  void aNewDefaultTakesTheFlagOffTheOldOne() throws Exception {
    JsonNode first = createOrderSeries("CO", ORDER_PATTERN, "");
    JsonNode second = createOrderSeries("WEB", "WEB-{SEQ:5}", ",\"isDefault\":true");
    assertTrue(second.get("isDefault").asBoolean());
    JsonNode old = get(first.get("id").asLong());
    assertFalse(old.get("isDefault").asBoolean());
    assertEquals(first.get("version").asInt() + 1, old.get("version").asInt());
    assertEquals("WEB-00001", issue(order("1", "1")));
  }

  @Test
  void createValidation() throws Exception {
    assertEquals(List.of("code:REQUIRED", "documentType:REQUIRED", "mode:REQUIRED", "pattern:REQUIRED"),
        errors(call("POST", "/numbering/series", "{}", manager)));
    assertEquals(List.of("code:INVALID_FORMAT", "id:READ_ONLY", "mode:INVALID_VALUE", "nope:UNKNOWN_FIELD",
        "startValue:OUT_OF_RANGE", "version:READ_ONLY"),
        errors(call("POST", "/numbering/series", """
            {"documentType":"test.order","code":"co x","pattern":"X{SEQ:4}","mode":"SOMETIMES","startValue":0,
             "id":1,"version":0,"nope":true}""", manager)));
    assertEquals(List.of("documentType:UNKNOWN_DOCUMENT_TYPE"), errors(call("POST", "/numbering/series", """
        {"documentType":"test.nope","code":"X","pattern":"X{SEQ:4}","mode":"GAPLESS"}""", manager)));
    assertEquals(List.of("pattern:INVALID_PATTERN"), errors(call("POST", "/numbering/series", """
        {"documentType":"test.order","code":"X","pattern":"X{CUSTOMER_NO:3}{SEQ:4}","mode":"GAPLESS"}""", manager)));
    assertEquals(List.of("mode:GAPLESS_REQUIRED"), errors(call("POST", "/numbering/series", """
        {"documentType":"test.invoice","code":"X","pattern":"X{SEQ:4}","mode":"GAPS_ALLOWED"}""", manager)));
  }

  @Test
  void codeIsUniquePerType() throws Exception {
    createOrderSeries("CO", ORDER_PATTERN, "");
    assertEquals(List.of("code:ALREADY_EXISTS"), errors(call("POST", "/numbering/series", """
        {"documentType":"test.order","code":"CO","pattern":"X{SEQ:4}","mode":"GAPLESS"}""", manager)));
    // Same code, another type: fine.
    create("""
        {"documentType":"test.invoice","code":"CO","pattern":"X{SEQ:4}","mode":"GAPLESS"}""");
  }

  @Test
  void createNeedsManage() throws Exception {
    rejected(403, "PERMISSION_DENIED", call("POST", "/numbering/series", """
        {"documentType":"test.order","code":"X","pattern":"X{SEQ:4}","mode":"GAPLESS"}""", reader));
  }

  // ---- read ----

  @Test
  void listIsPerCompanyAndFilterable() throws Exception {
    createOrderSeries("CO", ORDER_PATTERN, "");
    createInvoiceSeries("INV");
    ok(201, call("POST", "/numbering/series",
        "{\"documentType\":\"test.order\",\"code\":\"THEIRS\",\"pattern\":\"T{SEQ:4}\",\"mode\":\"GAPLESS\"}",
        outsider));

    JsonNode all = query("/numbering/series", null, reader);
    assertEquals(2, all.size());
    assertEquals(INVOICE, all.get(0).get("documentType").asText()); // by document type, then code
    JsonNode orders = query("/numbering/series", whereEquals("documentType", ORDER), reader);
    assertEquals(1, orders.size());
    assertEquals("CO", orders.get(0).get("code").asText());
    rejected(403, "PERMISSION_DENIED", call("QUERY", "/numbering/series", "{}", nobody));
  }

  @Test
  void anotherCompanysSeriesIsNotFound() throws Exception {
    long id = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    rejected(404, "NOT_FOUND", call("GET", "/numbering/series/" + id, null, outsider));
    rejected(404, "NOT_FOUND", call("PATCH", "/numbering/series/" + id, "{\"version\":0}", outsider));
    rejected(404, "NOT_FOUND", call("GET", "/numbering/series/" + id + "/counters", null, outsider));
    rejected(404, "NOT_FOUND", call("GET", "/numbering/series/abc", null, reader));
    rejected(404, "NOT_FOUND", call("GET", "/numbering/series/999999", null, reader));
  }

  @Test
  void theBuiltInDefaultShowsUpOnceUsed() throws Exception {
    assertEquals("CO-00101000001", issue(order("1", "1")));
    JsonNode s = query("/numbering/series", null, reader).get(0);
    assertEquals("CO", s.get("code").asText());
    assertTrue(s.get("isDefault").asBoolean());
    assertEquals(3, get(s.get("id").asLong()).get("_meta").get("locked").size()); // used
    // nobody asked for it in person: created by SYSTEM
    long system = uow.executeReadOnly(u -> Jdbc.queryFirst(u, "SELECT id FROM users WHERE user_no = 'SYSTEM'",
        rs -> rs.getLong(1)).orElseThrow());
    assertEquals(system, s.get("createdBy").asLong());
    assertEquals(system, s.get("updatedBy").asLong());
  }

  // ---- delete ----

  @Test
  void deleteAnUnusedSeries() throws Exception {
    createOrderSeries("CO", ORDER_PATTERN, "");                     // the default
    long id = createOrderSeries("CX", ORDER_PATTERN, "").get("id").asLong();
    String path = "/numbering/series/" + id;

    assertEquals(List.of("version:REQUIRED"), errors(call("DELETE", path, null, manager)));
    rejected(403, "PERMISSION_DENIED", call("DELETE", path + "?version=0", null, reader));
    rejected(404, "NOT_FOUND", call("DELETE", path + "?version=0", null, outsider));
    ok(200, call("PATCH", path, "{\"version\":0,\"description\":\"x\"}", manager));
    rejected(409, "VERSION_CONFLICT", call("DELETE", path + "?version=0", null, manager));

    assertEquals(204, call("DELETE", path + "?version=1", null, manager).statusCode());
    rejected(404, "NOT_FOUND", call("GET", path, null, reader));
    rejected(404, "NOT_FOUND", call("DELETE", path + "?version=2", null, manager));
    JsonNode list = query("/numbering/series", null, reader);
    assertEquals(1, list.size());
    assertEquals("CO", list.get(0).get("code").asText());
    // the row stays, its code too
    assertEquals(List.of("code:ALREADY_EXISTS"), errors(call("POST", "/numbering/series", """
        {"documentType":"test.order","code":"CX","pattern":"X{SEQ:4}","mode":"GAPS_ALLOWED"}""", manager)));
    assertEquals("DELETED", uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT action FROM audit_log WHERE entity = 'numberSeries' AND entity_id = ? ORDER BY id DESC LIMIT 1",
        rs -> rs.getString(1), id).orElseThrow()));
  }

  @Test
  void theDefaultAndAUsedSeriesStay() throws Exception {
    long def = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    rejected(409, "NUMBER_SERIES_IS_DEFAULT", call("DELETE", "/numbering/series/" + def + "?version=0", null,
        manager));

    long used = createOrderSeries("CX", ORDER_PATTERN, "").get("id").asLong();
    issue(order("1", "1").series("CX"));
    assertFalse(get(used).get("_meta").get("can").get("delete").asBoolean());
    rejected(409, "NUMBER_SERIES_IN_USE", call("DELETE", "/numbering/series/" + used + "?version=0", null,
        manager));
  }

  @Test
  void aDeletedSeriesIssuesNoNumbers() throws Exception {
    createOrderSeries("CO", ORDER_PATTERN, "");
    long id = createOrderSeries("CX", ORDER_PATTERN, "").get("id").asLong();
    assertEquals(204, call("DELETE", "/numbering/series/" + id + "?version=0", null, manager).statusCode());
    ConflictException e = assertThrows(ConflictException.class, () -> issue(order("1", "1").series("CX")));
    assertEquals("NUMBER_SERIES_NOT_FOUND", e.code());
  }

  // ---- change ----

  @Test
  void patchUnusedSeries() throws Exception {
    JsonNode s = createOrderSeries("CO", ORDER_PATTERN, "");
    long id = s.get("id").asLong();
    JsonNode changed = ok(200, call("PATCH", "/numbering/series/" + id, """
        {"version":0,"description":"Stores","pattern":"C{STORE_NO:3}{TERMINAL_NO:3}-{SEQ:4}","startValue":50}""",
        manager));
    assertEquals(1, changed.get("version").asInt());
    assertEquals("Stores", changed.get("description").asText());
    assertEquals(50, changed.get("startValue").asLong());
    assertEquals("C001001-0050", issue(order("1", "1")));
  }

  @Test
  void patchNeedsTheCurrentVersion() throws Exception {
    long id = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    assertEquals(List.of("version:REQUIRED"),
        errors(call("PATCH", "/numbering/series/" + id, "{\"description\":\"x\"}", manager)));
    ok(200, call("PATCH", "/numbering/series/" + id, "{\"version\":0,\"description\":\"x\"}", manager));
    rejected(409, "VERSION_CONFLICT",
        call("PATCH", "/numbering/series/" + id, "{\"version\":0,\"description\":\"y\"}", manager));
  }

  @Test
  void aUsedSeriesKeepsItsShape() throws Exception {
    long id = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    issue(order("1", "1"));
    assertEquals(3, get(id).get("_meta").get("locked").size());
    for (String change : List.of("\"pattern\":\"X{SEQ:4}\"", "\"mode\":\"GAPLESS\"", "\"startValue\":7")) {
      rejected(409, "NUMBER_SERIES_IN_USE",
          call("PATCH", "/numbering/series/" + id, "{\"version\":0," + change + "}", manager));
    }
    // What doesn't change the numbers still can.
    JsonNode s = ok(200, call("PATCH", "/numbering/series/" + id,
        "{\"version\":0,\"description\":\"Stores\",\"pattern\":\"" + ORDER_PATTERN + "\",\"isEnabled\":false}",
        manager));
    assertFalse(s.get("isEnabled").asBoolean());
  }

  @Test
  void patchRules() throws Exception {
    long id = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    assertEquals(List.of("code:READ_ONLY", "documentType:READ_ONLY", "used:READ_ONLY"),
        errors(call("PATCH", "/numbering/series/" + id, """
            {"version":0,"code":"X","documentType":"test.invoice","used":true}""", manager)));
    // Checked once the body is well formed.
    assertEquals(List.of("isDefault:CANNOT_UNSET"),
        errors(call("PATCH", "/numbering/series/" + id, "{\"version\":0,\"isDefault\":false}", manager)));
    assertEquals(List.of("pattern:INVALID_PATTERN"), errors(call("PATCH", "/numbering/series/" + id,
        "{\"version\":0,\"pattern\":\"CO{SEQ:4}{SEQ:4}\"}", manager)));
    rejected(403, "PERMISSION_DENIED", call("PATCH", "/numbering/series/" + id, "{\"version\":0}", reader));
  }

  @Test
  void patchMakesAnotherSeriesTheDefault() throws Exception {
    long co = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    long web = createOrderSeries("WEB", "WEB-{SEQ:5}", "").get("id").asLong();
    ok(200, call("PATCH", "/numbering/series/" + web, "{\"version\":0,\"isDefault\":true}", manager));
    assertFalse(get(co).get("isDefault").asBoolean());
    assertTrue(get(web).get("isDefault").asBoolean());
  }

  @Test
  void aGaplessRequiredTypeRefusesGapsOnPatch() throws Exception {
    long id = create("{\"documentType\":\"test.invoice\",\"code\":\"INV\",\"pattern\":\"I{SEQ:4}\","
        + "\"mode\":\"GAPLESS\"}").get("id").asLong();
    assertEquals(List.of("mode:GAPLESS_REQUIRED"), errors(call("PATCH", "/numbering/series/" + id,
        "{\"version\":0,\"mode\":\"GAPS_ALLOWED\"}", manager)));
  }

  // ---- counters ----

  @Test
  void countersShowTheNextNumber() throws Exception {
    long id = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    issue(order("12", "3"));
    issue(order("12", "3"));
    issue(order("12", "4"));
    JsonNode counters = ok(200, call("GET", "/numbering/series/" + id + "/counters", null, reader));
    assertEquals(2, counters.size());
    JsonNode first = counters.get(0);
    assertEquals("STORE_NO=012;TERMINAL_NO=03", first.get("scope").asText());
    assertEquals("{\"STORE_NO\":\"012\",\"TERMINAL_NO\":\"03\"}", first.get("params").toString());
    assertEquals(2, first.get("lastNumber").asLong());
    assertEquals(3, first.get("nextNumber").asLong());
    assertEquals("CO-01203000003", first.get("next").asText());
  }

  @Test
  void countersAreAReadOnlyResourceOfTheSeriesCompany() throws Exception {
    long id = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    issue(order("12", "3"));
    issue(order("12", "4"));
    ok(201, call("POST", "/numbering/series",
        "{\"documentType\":\"test.invoice\",\"code\":\"THEIRS\",\"pattern\":\"T{SEQ:4}\",\"mode\":\"GAPLESS\"}",
        outsider));
    uow.execute(u -> numbers.next(u, NumberRequest.of(OTHER, INVOICE)));

    JsonNode rows = query("/numbering/counters", whereEquals("seriesId", id), reader);
    assertEquals(2, rows.size());
    assertEquals("STORE_NO=012;TERMINAL_NO=03", rows.get(0).get("scope").asText());
    assertEquals(1, rows.get(0).get("lastNumber").asLong());
    assertEquals(2, query("/numbering/counters", null, reader).size()); // not OTHER's
    assertEquals(1, query("/numbering/counters", null, outsider).size());
    rejected(403, "PERMISSION_DENIED", call("QUERY", "/numbering/counters", "{}", nobody));
  }

  @Test
  void setNextContinuesAnOldSystem() throws Exception {
    long id = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    JsonNode series = ok(200, call("POST", "/numbering/series/" + id + "/counters/set-next",
        "{\"params\":{\"STORE_NO\":\"12\",\"TERMINAL_NO\":3},\"nextNumber\":5001}", manager));
    assertEquals(id, series.get("id").asLong()); // answers with the series, as GET shows it
    assertEquals(3, series.get("_meta").get("locked").size());
    JsonNode counter = counters(id).get(0);
    assertEquals("CO-01203005001", counter.get("next").asText());
    assertEquals(5000, counter.get("lastNumber").asLong());
    assertEquals("CO-01203005001", issue(order("12", "3")));
    // Other terminals are untouched.
    assertEquals("CO-01204000001", issue(order("12", "4")));
  }

  @Test
  void theSetNextActionIsOfferedOnSeriesWithoutParameters() throws Exception {
    JsonNode invoices = createInvoiceSeries("INV");
    long id = invoices.get("id").asLong();
    assertEquals("setNext", invoices.get("_meta").get("actions").get(0).get("name").asText());
    assertEquals("[]", get(id).get("_meta").get("actions").toString()); // a reader may not
    // the action's dialog sends nextNumber alone
    ok(200, call("POST", "/numbering/series/" + id + "/counters/set-next", "{\"nextNumber\":42}", manager));
    assertEquals("I0042", uow.execute(u -> numbers.next(u, NumberRequest.of(ACME, INVOICE))));
  }

  @Test
  void setNextOnlyMovesUp() throws Exception {
    long id = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    issue(order("1", "1"));
    issue(order("1", "1"));
    String path = "/numbering/series/" + id + "/counters/set-next";
    rejected(409, "COUNTER_CANNOT_DECREASE",
        call("POST", path, "{\"params\":{\"STORE_NO\":\"1\",\"TERMINAL_NO\":\"1\"},\"nextNumber\":2}", manager));
    // The current next number: accepted, nothing changes.
    ok(200, call("POST", path, "{\"params\":{\"STORE_NO\":\"1\",\"TERMINAL_NO\":\"1\"},\"nextNumber\":3}", manager));
    assertEquals(2, counters(id).get(0).get("lastNumber").asLong());
    ok(200, call("POST", path, "{\"params\":{\"STORE_NO\":\"1\",\"TERMINAL_NO\":\"1\"},\"nextNumber\":10}", manager));
    assertEquals("CO-00101000010", issue(order("1", "1")));
  }

  @Test
  void setNextValidation() throws Exception {
    long id = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    String path = "/numbering/series/" + id + "/counters/set-next";
    assertEquals(List.of("nextNumber:REQUIRED"), errors(call("POST", path, "{}", manager)));
    assertEquals(List.of("nextNumber:OUT_OF_RANGE", "params.STORE_NO:INVALID_TYPE", "x:UNKNOWN_FIELD"),
        errors(call("POST", path, "{\"params\":{\"STORE_NO\":[1]},\"nextNumber\":0,\"x\":1}", manager)));
    assertEquals(List.of("params.STORE_NO:TOO_LONG", "params.TERMINAL_NO:REQUIRED"),
        errors(call("POST", path, "{\"params\":{\"STORE_NO\":\"1234\"},\"nextNumber\":5}", manager)));
    rejected(403, "PERMISSION_DENIED", call("POST", path,
        "{\"params\":{\"STORE_NO\":\"1\",\"TERMINAL_NO\":\"1\"},\"nextNumber\":5}", reader));
  }

  // ---- history ----

  @Test
  void historyRecordsChangesAndCounterMoves() throws Exception {
    long id = createOrderSeries("CO", ORDER_PATTERN, "").get("id").asLong();
    ok(200, call("PATCH", "/numbering/series/" + id, "{\"version\":0,\"description\":\"Stores\"}", manager));
    ok(200, call("POST", "/numbering/series/" + id + "/counters/set-next",
        "{\"params\":{\"STORE_NO\":\"1\",\"TERMINAL_NO\":\"1\"},\"nextNumber\":100}", manager));
    ok(200, call("POST", "/numbering/series/" + id + "/counters/set-next",
        "{\"params\":{\"STORE_NO\":\"1\",\"TERMINAL_NO\":\"1\"},\"nextNumber\":200}", manager));

    JsonNode history = ok(200, call("GET", "/numbering/series/" + id + "/history", null, admin)).get("data");
    List<String> actions = new ArrayList<>();
    history.forEach(e -> actions.add(e.get("action").asText()));
    assertEquals(List.of("COUNTER_SET", "COUNTER_SET", "UPDATED", "CREATED"), actions);
    JsonNode moved = history.get(0).get("changes").get("counters[STORE_NO=001;TERMINAL_NO=01].nextNumber");
    assertEquals(100, moved.get("old").asLong());
    assertEquals(200, moved.get("new").asLong());
    assertTrue(history.get(2).get("changes").has("description"));
    assertEquals(ORDER, history.get(3).get("changes").get("documentType").get("new").asText());
    // The manager role lacks audit.history.read.
    rejected(403, "PERMISSION_DENIED", call("GET", "/numbering/series/" + id + "/history", null, manager));
  }
}
