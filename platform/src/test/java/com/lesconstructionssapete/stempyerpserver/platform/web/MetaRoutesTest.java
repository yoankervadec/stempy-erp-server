package com.lesconstructionssapete.stempyerpserver.platform.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.query.QueryLimits;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.FakeDataSource;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestJob;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestPart;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestStock;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestWidget;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;

/**
 * GET /meta over real HTTP, with resources registered the way ModuleHost
 * does: two modules, a read-only resource, a hand-written write, a reference.
 */
class MetaRoutesTest {

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private final HttpClient http = HttpClient.newHttpClient();
  private WebServer server;

  @AfterEach
  @SuppressWarnings("unused")
  void stop() {
    if (server != null) {
      server.stop();
    }
  }

  private static PermissionRegistry permissions() {
    return new PermissionRegistry()
        .declare(AuditLog.READ_PERMISSION, "See histories")
        .declare("widget.widget.read", "View widgets")
        .declare("widget.cost.read", "See widget costs")
        .declareEntity("inv.part", "parts")
        .declare("part.note.write", "Write part notes")
        .declare("inv.stock.read", "View stock")
        .declare("inv.stock.manage", "Change stock")
        .declare("stock.value.read", "See stock value")
        .declare("sys.job.read", "View system jobs");
  }

  /** Test texts: i18n/metatest.yaml (test resources). */
  private final Messages messages = Messages.load(MetaRoutesTest.class.getClassLoader(), List.of("metatest"));

  private void start() {
    PermissionRegistry registry = permissions();
    var checker = new PermissionChecker(registry);
    var catalog = new ResourceCatalog();
    var eventBus = new EventBus();
    eventBus.freeze();
    var endpoints = new EntityEndpoints(new UnitOfWorkFactory(new FakeDataSource(List.of())), QueryLimits.defaults(),
        checker, eventBus, Clock.systemUTC(), new AuditLog(JSON), Optional::empty, catalog, messages);
    server = new WebServer(new WebServerConfig("127.0.0.1", 0), new ExceptionMapper(new ErrorTranslator()),
        new DevAuthFilter()::handle);
    server.start(routes -> {
      catalog.enterModule("widgets");
      endpoints.register(routes, "/widgets", TestWidget.DEF, "widget.widget", Action.READ);
      catalog.enterModule("system");
      endpoints.register(routes, "/system-jobs", TestJob.DEF, "sys.job", Action.READ);
      endpoints.lookup(TestJob.DEF, TestJob.CRON, () -> TestPart.DEF, "code", Map.of("name", "Cron", "code", "C"));
      catalog.enterModule("inventory");
      endpoints.register(routes, "/parts", TestPart.DEF, "inv.part");
      endpoints.register(routes, "/stock", TestStock.DEF, "inv.stock", Action.READ);
      endpoints.declareWrite(TestStock.DEF, Action.UPDATE, "inv.stock.manage");
      endpoints.layout(TestStock.DEF, RecordLayout.of(TestStock.DEF)
          .section("general", 2, TestStock.PART_ID, TestStock.STATUS, TestStock.QUANTITY)
          .section("value", 1, TestStock.VALUE)
          .promoted(TestStock.STATUS, TestStock.VALUE)
          .additional(TestStock.QUANTITY)
          .visibleWhen(TestStock.QUANTITY, TestStock.STATUS, "AVAILABLE")
          .summary(TestStock.VALUE)
          .customTab("moves", "note", "quantity"));
      endpoints.action(TestStock.DEF, ResourceAction.onRecord("lock").post("/lock").permission("inv.stock.manage")
          .param(ActionParam.string("pin").required().secret())
          .param(ActionParam.string("reason")));
      endpoints.screen(Screen.of("stockCount", "/inventory/counts").permission("inv.stock.read", "inv.stock.manage")
          .capability("manage", "inv.stock.manage")
          .texts("counter", "quantity")
          .values("state", "OPEN", "DONE")
          .fields("count",
              ScreenField.oneOf("state", "state").required(),
              ScreenField.string("counter").maxLength(20).visibleWhen("state", "OPEN"),
              ScreenField.decimal("quantity").min("0").createOnly(),
              ScreenField.string("partCodes").multiple().lookup(() -> TestPart.DEF, "code"),
              ScreenField.timestamp("countedAt").readOnly())
          .writableWith("count", "manage"));
      endpoints.report(routes, Report.of("stockValue", "/inventory/reports/value").permission("inv.stock.read")
          .param(ActionParam.string("partName"))
          .param(ActionParam.string("partCode").lookup(() -> TestPart.DEF, "code")
              .lookupWhere("name", "partName").lookupWhereValue("code", "A"))
          .figure("total", FieldType.DECIMAL, Format.MONEY)
          .figure("lines", FieldType.LONG, null)
          .rows("rows")
          .column("quantity", FieldType.DECIMAL)
          .column("value", FieldType.DECIMAL, Format.MONEY)
          .currency("currency")
          .data((rc, p) -> Map.of("currency", "CAD", "rows", List.of())));
      catalog.freeze();
      new MetaRoutes(catalog, checker, messages).register(routes);
    });
  }

  private HttpResponse<String> get(String permissions, String... headers) throws IOException, InterruptedException {
    List<String> all = new ArrayList<>(List.of(DevAuthFilter.USER_HEADER, "7", DevAuthFilter.COMPANY_HEADER, "42",
        DevAuthFilter.PERMISSIONS_HEADER, permissions));
    all.addAll(List.of(headers));
    HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + MetaRoutes.PATH))
        .headers(all.toArray(String[]::new)).GET().build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode meta(String permissions, String... headers) throws IOException, InterruptedException {
    HttpResponse<String> r = get(permissions, headers);
    assertEquals(200, r.statusCode(), r.body());
    return JSON.readTree(r.body());
  }

  private static JsonNode resource(JsonNode meta, String key) {
    for (JsonNode r : meta.get("resources")) {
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
    return null;
  }

  @Test
  void listsOnlyTheResourcesAndFieldsTheCallerCanRead() throws Exception {
    start();

    JsonNode meta = meta("widget.widget.read");

    assertEquals(MetaRoutes.API_VERSION, meta.get("apiVersion").asInt());
    assertEquals(1, meta.get("resources").size());
    JsonNode widget = resource(meta, "widget");
    assertEquals("widgets", widget.get("module").asText());
    assertEquals("/widgets", widget.get("path").asText());
    assertTrue(widget.get("can").get("read").asBoolean());
    assertFalse(widget.get("can").get("create").asBoolean());
    assertFalse(widget.get("can").get("history").asBoolean());
    // cost needs widget.cost.read
    assertTrue(field(widget, "name") != null);
    assertEquals(null, field(widget, "cost"));
    assertEquals("[{\"module\":\"widgets\",\"label\":\"Widgets\",\"resources\":[\"widget\"],\"reports\":[],\"screens\":[]}]",
        meta.get("menu").toString());
  }

  @Test
  void describesFieldsWithTheirRulesAndOperators() throws Exception {
    start();

    JsonNode name = field(resource(meta("widget.widget.read"), "widget"), "name");

    assertEquals("string", name.get("type").asText());
    assertTrue(name.get("required").asBoolean());
    assertEquals(5, name.get("maxLength").asInt());
    assertTrue(name.get("sortable").asBoolean());
    assertTrue(name.get("operators").toString().contains("\"startsWith\""));
    assertFalse(name.get("writable").get("create").asBoolean());
  }

  @Test
  void writableFollowsTheActionTheFieldAndItsWritePermission() throws Exception {
    start();

    JsonNode part = resource(meta("inv.part.read, inv.part.create, inv.part.update, inv.part.delete"), "part");

    assertTrue(part.get("can").get("delete").asBoolean());
    assertEquals("id", part.get("idField").asText());
    assertEquals("version", part.get("versionField").asText());
    // immutable: set on create only
    assertEquals("{\"create\":true,\"update\":false}", field(part, "code").get("writable").toString());
    assertEquals("{\"create\":true,\"update\":true}", field(part, "name").get("writable").toString());
    // needs part.note.write
    assertEquals("{\"create\":false,\"update\":false}", field(part, "note").get("writable").toString());
    // server-managed
    assertEquals("{\"create\":false,\"update\":false}", field(part, "createdAt").get("writable").toString());
    assertFalse(field(part, "id").get("writable").get("create").asBoolean());
  }

  @Test
  void aHandWrittenWriteCountsAsTheAction() throws Exception {
    start();

    JsonNode stock = resource(meta("inv.stock.read, inv.stock.manage"), "stock");

    assertFalse(stock.get("can").get("create").asBoolean());
    assertTrue(stock.get("can").get("update").asBoolean());
    assertTrue(field(stock, "quantity").get("writable").get("update").asBoolean());
  }

  @Test
  void aForeignKeyIsAReferenceOnlyWhenTheTargetIsReadable() throws Exception {
    start();

    JsonNode withParts = field(resource(meta("inv.stock.read, inv.part.read"), "stock"), "partId");
    JsonNode withoutParts = field(resource(meta("inv.stock.read"), "stock"), "partId");

    assertEquals("reference", withParts.get("type").asText());
    assertEquals("part", withParts.get("ref").asText());
    assertEquals("integer", withoutParts.get("type").asText());
    assertFalse(withoutParts.has("ref"));
  }

  @Test
  void enumsListTheirValuesAndBoundsAreSent() throws Exception {
    start();

    JsonNode stock = resource(meta("inv.stock.read, stock.value.read, " + AuditLog.READ_PERMISSION), "stock");

    // the default language: French
    assertEquals("[{\"value\":\"AVAILABLE\",\"label\":\"Disponible\"},{\"value\":\"RESERVED\",\"label\":\"Reserved\"}]",
        field(stock, "status").get("values").toString());
    assertEquals("enum", field(stock, "status").get("type").asText());
    assertEquals("0", field(stock, "quantity").get("min").asText());
    assertEquals("100000", field(stock, "quantity").get("max").asText());
    assertTrue(field(stock, "value") != null);
    assertTrue(stock.get("can").get("history").asBoolean());
  }

  @Test
  void theSameAnswerIs304WithItsETag() throws Exception {
    start();
    HttpResponse<String> first = get("widget.widget.read");
    String etag = first.headers().firstValue("ETag").orElseThrow();

    HttpResponse<String> again = get("widget.widget.read", "If-None-Match", etag);
    HttpResponse<String> otherUser = get("widget.widget.read, widget.cost.read", "If-None-Match", etag);

    assertEquals(304, again.statusCode());
    assertEquals("", again.body());
    assertEquals(200, otherUser.statusCode());
    assertFalse(etag.equals(otherUser.headers().firstValue("ETag").orElseThrow()));
  }

  @Test
  void needsAnAuthenticatedCaller() throws Exception {
    start();
    HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + MetaRoutes.PATH))
        .GET().build();

    assertEquals(401, http.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
  }

  @Test
  void catalogRefusesAnEntityTwiceAWriteWithoutReadsAndLateRegistrations() {
    var catalog = new ResourceCatalog();
    assertThrows(IllegalStateException.class,
        () -> catalog.add("/parts", TestPart.DEF, "inv.part", java.util.Set.of(Action.READ)));
    catalog.enterModule("inventory");
    catalog.add("/parts", TestPart.DEF, "inv.part", java.util.Set.of(Action.READ));
    assertThrows(IllegalStateException.class,
        () -> catalog.add("/parts-again", TestPart.DEF, "inv.part", java.util.Set.of(Action.READ)));
    assertThrows(IllegalStateException.class, () -> catalog.declareWrite(TestStock.DEF, Action.UPDATE, "x.y.z"));
    assertThrows(IllegalArgumentException.class, () -> catalog.declareWrite(TestPart.DEF, Action.READ, "x.y.z"));
    catalog.freeze();
    assertThrows(IllegalStateException.class, () -> catalog.enterModule("late"));
  }

  // ---- UI hints (§23.4) ----

  @Test
  void undeclaredHintsGetTheirDefaults() throws Exception {
    start();

    JsonNode widget = resource(meta("widget.widget.read"), "widget");

    // no unique string field: the id names a widget
    assertEquals("id", widget.get("title").asText());
    assertTrue(widget.get("subtitle").isNull());
    // filterable or sortable, readable, not the id
    assertEquals("[\"name\"]", widget.get("listColumns").toString());
    assertEquals("[{\"field\":\"id\",\"dir\":\"desc\"}]", widget.get("defaultSort").toString());
  }

  @Test
  void declaredHintsAreSent() throws Exception {
    start();

    JsonNode part = resource(meta("inv.part.read"), "part");

    assertEquals("code", part.get("title").asText());
    assertEquals("name", part.get("subtitle").asText());
    assertEquals("[\"code\",\"name\"]", part.get("listColumns").toString());
    assertEquals("[{\"field\":\"code\",\"dir\":\"asc\"}]", part.get("defaultSort").toString());
    assertEquals("multiline", field(part, "note").get("format").asText());
    assertFalse(field(part, "name").has("format"));
    assertTrue(field(part, "note").get("quickEntry").asBoolean());
    assertFalse(field(part, "name").has("quickEntry"));
  }

  @Test
  void decimalsCarryTheirScaleAndMoneyItsCurrency() throws Exception {
    start();

    JsonNode stock = resource(meta("inv.stock.read, stock.value.read, inv.part.read"), "stock");

    assertEquals(3, field(stock, "quantity").get("scale").asInt());
    JsonNode value = field(stock, "value");
    assertEquals(MetaRoutes.DEFAULT_SCALE, value.get("scale").asInt());
    assertEquals("money", value.get("format").asText());
    assertEquals("currencyId", value.get("currencyField").asText());
    assertFalse(field(stock, "partId").has("scale"));
    // references() without a relation
    assertEquals("part", field(stock, "replacementId").get("ref").asText());
  }

  @Test
  void hintsOnUnreadableFieldsAreLeftOut() throws Exception {
    start();

    JsonNode stock = resource(meta("inv.stock.read"), "stock");

    // value needs stock.value.read
    assertEquals("[\"partId\",\"status\"]", stock.get("listColumns").toString());
    assertEquals("integer", field(stock, "replacementId").get("type").asText());
  }

  // ---- labels (§23.5) ----

  @Test
  void labelsAreInTheCallersLanguage() throws Exception {
    start();

    JsonNode fr = meta("inv.part.read, inv.stock.read", DevAuthFilter.LANGUAGE_HEADER, "fr");
    JsonNode en = meta("inv.part.read, inv.stock.read", DevAuthFilter.LANGUAGE_HEADER, "en");

    assertEquals("fr", fr.get("language").asText());
    assertEquals("Inventaire", fr.get("menu").get(0).get("label").asText());
    JsonNode part = resource(fr, "part");
    assertEquals("Pièces", part.get("label").asText());
    assertEquals("Pièce", part.get("labelOne").asText());
    assertEquals("Code de pièce", field(part, "code").get("label").asText());
    assertEquals("Parts", resource(en, "part").get("label").asText());
    assertEquals("Part code", field(resource(en, "part"), "code").get("label").asText());
    // a French label missing: the English one
    JsonNode status = field(resource(fr, "stock"), "status").get("values");
    assertEquals("Disponible", status.get(0).get("label").asText());
    // no label anywhere: the humanized name
    assertEquals("Reserved", status.get(1).get("label").asText());
    assertEquals("Part id", field(resource(fr, "stock"), "partId").get("label").asText());
    assertEquals("Stock", resource(fr, "stock").get("labelOne").asText());
  }

  @Test
  void eachLanguageHasItsOwnETag() throws Exception {
    start();
    String fr = get("inv.part.read", DevAuthFilter.LANGUAGE_HEADER, "fr").headers().firstValue("ETag").orElseThrow();
    String en = get("inv.part.read", DevAuthFilter.LANGUAGE_HEADER, "en").headers().firstValue("ETag").orElseThrow();

    assertFalse(fr.equals(en));
  }

  // ---- layouts (§23.7) ----

  @Test
  void anEntityWithoutALayoutGetsADerivedOne() throws Exception {
    start();

    JsonNode layout = resource(meta("inv.part.read, inv.stock.read, " + AuditLog.READ_PERMISSION), "part")
        .get("layout");

    assertTrue(layout.get("derived").asBoolean());
    JsonNode general = layout.get("sections").get(0);
    assertEquals("general", general.get("name").asText());
    assertEquals("[\"code\",\"name\",\"note\"]", general.get("fields").toString());
    JsonNode record = layout.get("sections").get(1);
    assertEquals("record", record.get("name").asText());
    assertEquals("[\"createdAt\",\"createdBy\",\"updatedAt\",\"updatedBy\"]", record.get("fields").toString());
    // one table per one-to-many relation; its rows: QUERY the stock where partId = the part's id
    JsonNode stock = layout.get("collections").get(0);
    assertEquals("stock", stock.get("name").asText());
    assertEquals("{\"resource\":\"stock\",\"field\":\"partId\"}", stock.get("source").toString());
    assertFalse(stock.get("editable").asBoolean());
    assertEquals("partId", stock.get("columns").get(0).get("name").asText());
    assertEquals("history", layout.get("tabs").get(0).get("name").asText());
  }

  @Test
  void aCallerOnlySeesTheTablesAndTabsTheyMayRead() throws Exception {
    start();

    JsonNode layout = resource(meta("inv.part.read"), "part").get("layout");

    assertEquals("[]", layout.get("collections").toString());
    assertEquals("[]", layout.get("tabs").toString());
  }

  @Test
  void aDeclaredLayoutIsSentAsDeclaredMinusWhatTheCallerCantRead() throws Exception {
    start();

    JsonNode withValue = resource(meta("inv.stock.read, stock.value.read"), "stock").get("layout");
    JsonNode without = resource(meta("inv.stock.read"), "stock").get("layout");

    assertFalse(withValue.get("derived").asBoolean());
    assertEquals(2, withValue.get("sections").get(0).get("columns").asInt());
    // the test texts have no section.general: the humanized name
    assertEquals("General", withValue.get("sections").get(0).get("label").asText());
    assertEquals("[\"value\"]", withValue.get("summary").toString());
    // importance (§23.15 D14): subsets of the section's fields, every field still listed in "fields"
    JsonNode general = withValue.get("sections").get(0);
    assertEquals("[\"partId\",\"status\",\"quantity\"]", general.get("fields").toString());
    assertEquals("[\"status\"]", general.get("promoted").toString());
    assertEquals("[\"quantity\"]", general.get("additional").toString());
    assertEquals("[\"value\"]", withValue.get("sections").get(1).get("promoted").toString());
    assertEquals("[]", withValue.get("sections").get(1).get("additional").toString());
    // the value needs stock.value.read: its section and the summary go
    assertEquals(1, without.get("sections").size());
    assertEquals("[]", without.get("summary").toString());
  }

  @Test
  void aLayoutsVisibleWhenIsSentOnTheFieldLikeAScreenFields() throws Exception {
    start();

    JsonNode stock = resource(meta("inv.stock.read"), "stock");

    assertEquals("{\"field\":\"status\",\"values\":[\"AVAILABLE\"]}", field(stock, "quantity").get("visibleWhen")
        .toString());
    assertFalse(field(stock, "status").has("visibleWhen"));
  }

  @Test
  void aJsonFieldIsTypedJsonUnsortableAndFilteredByIsNullOnly() throws Exception {
    start();

    JsonNode parameters = field(resource(meta("sys.job.read"), "systemJob"), "parameters");

    assertEquals("json", parameters.get("type").asText());
    assertFalse(parameters.get("sortable").asBoolean());
    assertEquals("[\"isNull\"]", parameters.get("operators").toString());
  }

  @Test
  void whereARecordOpensIsTheClientsChoice() throws Exception {
    start();

    // every record opens in a modal (§23.15 A5): no "presentation" any more
    assertFalse(resource(meta("inv.part.read"), "part").has("presentation"));
  }

  // ---- secret parameters, custom tabs, screens (§23.12) ----

  @Test
  void aSecretParameterIsMarkedSoTheClientMasksIt() throws Exception {
    start();

    JsonNode params = resource(meta("inv.stock.read, inv.stock.manage"), "stock").get("actions").get(0).get("params");

    assertTrue(params.get(0).get("secret").asBoolean());
    assertFalse(params.get(1).get("secret").asBoolean());
    assertThrows(IllegalArgumentException.class, () -> ActionParam.integer("pin").secret());
  }

  @Test
  void aReportsMoneyColumnsAndFiguresNameTheAnswersCurrency() throws Exception {
    start();

    JsonNode report = meta("inv.stock.read").get("reports").get(0);

    assertEquals("stockValue", report.get("key").asText());
    assertEquals("currency", report.get("figures").get(0).get("currencyField").asText());
    assertFalse(report.get("figures").get(1).has("currencyField"));
    assertFalse(report.get("columns").get(0).has("currencyField"));
    assertEquals("currency", report.get("columns").get(1).get("currencyField").asText());
    assertThrows(IllegalArgumentException.class, () -> Report.of("x", "/x").currency("not a path"));
  }

  @Test
  void aLookupParameterOffersAPickerOnlyToACallerWhoCanReadTheTarget() throws Exception {
    start();

    JsonNode param = meta("inv.stock.read, inv.part.read").get("reports").get(0).get("params").get(1);
    assertEquals("string", param.get("type").asText());
    assertEquals("{\"resource\":\"part\",\"field\":\"code\",\"where\":[{\"field\":\"name\",\"param\":\"partName\"},"
        + "{\"field\":\"code\",\"value\":\"A\"}]}", param.get("lookup").toString());
    assertFalse(meta("inv.stock.read").get("reports").get(0).get("params").get(1).has("lookup"));
  }

  @Test
  void aFieldLookupOffersAPickerOnlyToACallerWhoCanReadTheTarget() throws Exception {
    start();

    JsonNode cron = field(resource(meta("sys.job.read, inv.part.read"), "systemJob"), "cron");
    assertEquals("string", cron.get("type").asText());
    // the conditions sorted by field
    assertEquals("{\"resource\":\"part\",\"field\":\"code\",\"where\":[{\"field\":\"code\",\"value\":\"C\"},"
        + "{\"field\":\"name\",\"value\":\"Cron\"}]}", cron.get("lookup").toString());
    assertFalse(field(resource(meta("sys.job.read"), "systemJob"), "cron").has("lookup"));
    assertFalse(field(resource(meta("sys.job.read, inv.part.read"), "systemJob"), "name").has("lookup"));
  }

  @Test
  void aFieldLookupIsCheckedWhenDeclared() {
    var endpoints = new EntityEndpoints(new UnitOfWorkFactory(new FakeDataSource(List.of())), QueryLimits.defaults(),
        new PermissionChecker(permissions()), new EventBus(), Clock.systemUTC(), new AuditLog(JSON), Optional::empty,
        new ResourceCatalog(), messages);
    @SuppressWarnings({"unchecked", "rawtypes"})
    Field<TestJob, String> partCode = (Field) TestPart.CODE;
    // not a field of that entity, no such target field, a target field that doesn't filter, a bad condition
    assertThrows(IllegalArgumentException.class, () -> endpoints.lookup(TestJob.DEF, partCode, () -> TestPart.DEF,
        "code", Map.of()));
    assertThrows(IllegalStateException.class, () -> endpoints.lookup(TestJob.DEF, TestJob.CRON, () -> TestPart.DEF,
        "nope", Map.of()));
    assertThrows(IllegalStateException.class, () -> endpoints.lookup(TestJob.DEF, TestJob.CRON, () -> TestPart.DEF,
        "note", Map.of()));
    assertThrows(IllegalStateException.class, () -> endpoints.lookup(TestJob.DEF, TestJob.CRON, () -> TestPart.DEF,
        "code", Map.of("missing", "x")));
  }

  @Test
  void aLookupIsCheckedWhenItsReportIsDeclared() {
    assertThrows(IllegalArgumentException.class, () -> ActionParam.integer("n").lookup(() -> TestPart.DEF, "code"));
    assertThrows(IllegalStateException.class, () -> ActionParam.string("n").lookupWhere("code", "x"));
    for (ActionParam bad : List.of(
        ActionParam.string("n").lookup(() -> TestPart.DEF, "nope"),
        ActionParam.string("n").lookup(() -> TestPart.DEF, "note"),
        ActionParam.string("n").lookup(() -> TestPart.DEF, "code").lookupWhere("code", "missing"),
        ActionParam.string("n").lookup(() -> TestPart.DEF, "code").lookupWhereValue("stock.id", 1))) {
      Report report = Report.of("r", "/r").permission("p").rows("rows").column("a", FieldType.STRING).param(bad)
          .data((rc, params) -> Map.of());
      assertThrows(IllegalStateException.class, report::check);
    }
  }

  @Test
  void aCustomTabCarriesItsLabelAndTexts() throws Exception {
    start();

    JsonNode tab = resource(meta("inv.stock.read", DevAuthFilter.LANGUAGE_HEADER, "fr"), "stock")
        .get("layout").get("tabs").get(0);

    assertEquals("moves", tab.get("name").asText());
    assertTrue(tab.get("custom").asBoolean());
    assertEquals("Mouvements", tab.get("label").asText());
    assertEquals("Remarque", tab.get("texts").get("note").asText()); // its own text
    assertEquals("Quantity", tab.get("texts").get("quantity").asText()); // none: humanized
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestStock.DEF).customTab("history"));
  }

  @Test
  void aScreenIsListedWithWhatTheCallerCanDoThere() throws Exception {
    start();

    JsonNode reader = meta("inv.stock.read", DevAuthFilter.LANGUAGE_HEADER, "fr");
    JsonNode manager = meta("inv.stock.read, inv.stock.manage");
    JsonNode outsider = meta("inv.part.read");

    JsonNode screen = reader.get("screens").get(0);
    assertEquals("stockCount", screen.get("key").asText());
    assertEquals("Inventaire physique", screen.get("label").asText());
    assertEquals("inventory", screen.get("module").asText());
    assertEquals("/inventory/counts", screen.get("path").asText());
    assertFalse(screen.get("can").get("manage").asBoolean());
    assertEquals("Compteur", screen.get("texts").get("counter").asText());
    assertEquals("[{\"value\":\"OPEN\",\"label\":\"Ouvert\"},{\"value\":\"DONE\",\"label\":\"Done\"}]",
        screen.get("values").get("state").toString());
    assertTrue(manager.get("screens").get(0).get("can").get("manage").asBoolean());
    // either permission opens it
    assertEquals("stockCount", meta("inv.stock.manage").get("screens").get(0).get("key").asText());
    for (JsonNode group : reader.get("menu")) {
      if (group.get("module").asText().equals("inventory")) {
        assertEquals("[\"stockCount\"]", group.get("screens").toString());
      }
    }
    assertEquals("[]", outsider.get("screens").toString());
  }

  @Test
  void aScreenDescribesItsFieldsLikeAResource() throws Exception {
    start();

    JsonNode reader = meta("inv.stock.read, inv.part.read", DevAuthFilter.LANGUAGE_HEADER, "fr");
    JsonNode fields = reader.get("screens").get(0).get("fields").get("count");
    assertEquals(5, fields.size());
    JsonNode state = fields.get(0);
    assertEquals("state", state.get("name").asText());
    assertEquals("enum", state.get("type").asText());
    assertEquals("[{\"value\":\"OPEN\",\"label\":\"Ouvert\"},{\"value\":\"DONE\",\"label\":\"Done\"}]",
        state.get("values").toString()); // the screen's own value list
    assertTrue(state.get("required").asBoolean());
    assertEquals("{\"create\":false,\"update\":false}", state.get("writable").toString()); // no manage
    JsonNode counter = fields.get(1);
    assertEquals("Compteur", counter.get("label").asText()); // the screen's text
    assertEquals(20, counter.get("maxLength").asInt());
    assertEquals("{\"field\":\"state\",\"values\":[\"OPEN\"]}", counter.get("visibleWhen").toString());
    assertEquals("decimal", fields.get(2).get("type").asText());
    JsonNode parts = fields.get(3);
    assertTrue(parts.get("multiple").asBoolean());
    assertEquals("part", parts.get("lookup").get("resource").asText());
    assertFalse(fields.get(4).has("visibleWhen"));
    assertEquals("Counted at", fields.get(4).get("label").asText()); // no text: humanized

    JsonNode manager = meta("inv.stock.read, inv.stock.manage").get("screens").get(0).get("fields").get("count");
    assertEquals("{\"create\":true,\"update\":true}", manager.get(0).get("writable").toString());
    assertEquals("{\"create\":true,\"update\":false}", manager.get(2).get("writable").toString()); // createOnly
    assertEquals("{\"create\":false,\"update\":false}", manager.get(4).get("writable").toString()); // readOnly
    assertFalse(manager.get(3).has("lookup")); // the parts can't be read: a plain string
  }

  @Test
  void screenFieldsAreCheckedWhenDeclared() {
    var catalog = new ResourceCatalog();
    catalog.enterModule("inventory");
    // a value list the screen doesn't have, a visibleWhen on no oneOf field, a writer that isn't a capability
    assertThrows(IllegalStateException.class, () -> catalog.screen(Screen.of("a", "/a").permission("p")
        .fields("g", ScreenField.oneOf("state", "nope"))));
    assertThrows(IllegalStateException.class, () -> catalog.screen(Screen.of("b", "/b").permission("p")
        .fields("g", ScreenField.string("x"), ScreenField.string("y").visibleWhen("x", "A"))));
    assertThrows(IllegalStateException.class, () -> catalog.screen(Screen.of("c", "/c").permission("p")
        .values("state", "A").fields("g", ScreenField.oneOf("s", "state"), ScreenField.string("y")
            .visibleWhen("s", "B"))));
    assertThrows(IllegalStateException.class, () -> catalog.screen(Screen.of("d", "/d").permission("p")
        .fields("g", ScreenField.string("x")).writableWith("g", "manage")));
    assertThrows(IllegalArgumentException.class, () -> Screen.of("e", "/e")
        .fields("g", ScreenField.string("x"), ScreenField.string("x")));
    assertThrows(IllegalArgumentException.class, () -> ScreenField.integer("n").lookup(() -> TestPart.DEF, "code"));
    // a field is a text: its label is checked like one, and naming it as a text too is fine
    catalog.screen(Screen.of("tally", "/tally").permission("p").fields("g", ScreenField.string("total"))
        .texts("total"));
    assertTrue(catalog.missingLabels(messages).contains("fr: screen.tally.text.total or field.total"));
  }

  @Test
  void aScreenNeedsAPermissionAndALabelInEveryLanguage() {
    var catalog = new ResourceCatalog();
    catalog.enterModule("inventory");
    assertThrows(IllegalStateException.class, () -> catalog.screen(Screen.of("bare", "/bare")));
    catalog.screen(Screen.of("stockCount", "/inventory/counts").permission("inv.stock.read").texts("counter"));
    assertThrows(IllegalStateException.class,
        () -> catalog.screen(Screen.of("stockCount", "/again").permission("inv.stock.read")));

    List<String> missing = catalog.missingLabels(messages);
    // "en: screen.stockCount" is there (metatest.yaml); the counter has a French text only
    assertTrue(missing.contains("en: screen.stockCount.text.counter or field.counter"), missing.toString());
    assertFalse(missing.stream().anyMatch(m -> m.startsWith("fr: screen.stockCount")), missing.toString());
    assertFalse(missing.stream().anyMatch(m -> m.contains("module.inventory")), missing.toString());

    // its menu group needs a label too
    catalog.enterModule("counting");
    catalog.screen(Screen.of("tally", "/counting/tally").permission("inv.stock.read"));
    assertTrue(catalog.missingLabels(messages).contains("fr: module.counting"));
    assertThrows(IllegalArgumentException.class, () -> Screen.of("tally", "/tally").permission());
  }
}
