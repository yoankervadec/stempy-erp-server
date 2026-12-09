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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.query.QueryLimits;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.FakeDataSource;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestPart;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestWidget;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;

/**
 * One record's "_meta", GET {path}/new and the actions in GET /meta
 * (docs/ARCHITECTURE.md §23.9), over real HTTP with a fake database that
 * returns one part.
 */
class RecordRoutesTest {

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private static final Messages MESSAGES = Messages.load(RecordRoutesTest.class.getClassLoader(),
      List.of("metatest"));
  private final HttpClient http = HttpClient.newHttpClient();
  private WebServer server;
  private ResourceCatalog catalog;
  /** What the bulk "archive" handler was given, in order: "id:reason". */
  private final List<String> archived = new ArrayList<>();

  /** A part whose code starts with "L" has a locked name; "Pump" can't be deleted; new ones get a note. */
  private static final RecordRules PART_RULES = new RecordRules() {
    @Override
    public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
      return String.valueOf(row.get("code")).startsWith("L") ? Set.of("name") : Set.of();
    }

    @Override
    public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
      return !"Pump".equals(row.get("name"));
    }

    @Override
    public Map<String, Object> defaults(UnitOfWork uow, RequestContext rc) {
      return Map.of("note", "new", "notAField", "ignored");
    }
  };

  private static final ResourceAction ARCHIVE = ResourceAction.onRecord("archive").post("/archive")
      .permission("inv.part.archive")
      .param(ActionParam.date("until").required().defaultWorkDate())
      .param(ActionParam.string("reason").maxLength(50))
      .confirm()
      .when(row -> !"Archived".equals(row.get("name")));

  @AfterEach
  @SuppressWarnings("unused")
  void stop() {
    if (server != null) {
      server.stop();
    }
  }

  private void start(Map<String, Object> part) {
    PermissionRegistry registry = new PermissionRegistry()
        .declare(AuditLog.READ_PERMISSION, "See histories")
        .declare("widget.widget.read", "View widgets")
        .declareEntity("inv.part", "parts")
        .declare("inv.part.archive", "Archive parts")
        .declare("part.note.write", "Write part notes");
    var checker = new PermissionChecker(registry);
    catalog = new ResourceCatalog();
    var eventBus = new EventBus();
    eventBus.freeze();
    var endpoints = new EntityEndpoints(new UnitOfWorkFactory(new FakeDataSource(List.of(part))),
        QueryLimits.defaults(), checker, eventBus, Clock.systemUTC(), new AuditLog(JSON), Optional::empty, catalog,
        MESSAGES);
    server = new WebServer(new WebServerConfig("127.0.0.1", 0), new ExceptionMapper(new ErrorTranslator()),
        new DevAuthFilter()::handle);
    server.start(routes -> {
      catalog.enterModule("inventory");
      endpoints.register(routes, "/widgets", TestWidget.DEF, "widget.widget", Action.READ);
      endpoints.register(routes, "/parts", TestPart.DEF, "inv.part");
      endpoints.rules(TestPart.DEF, PART_RULES);
      endpoints.action(TestPart.DEF, ARCHIVE);
      // the single route first: the bulk one must still win over {id} = "bulk"
      routes.post("/parts/{id}/archive", ctx -> ctx.status(299));
      // id 2 is refused, id 3 fails unexpectedly, the others pass
      endpoints.bulk(routes, TestPart.DEF, ARCHIVE, (rc, id, params) -> {
        if (id == 2) {
          throw new ConflictException("PART_IN_USE", "Part P-2 is in use").param("code", "P-2");
        }
        if (id == 3) {
          throw new IllegalStateException("boom");
        }
        archived.add(id + ":" + params.path("reason").asText(""));
      });
      endpoints.action(TestPart.DEF, ResourceAction.onResource("import").post("/import").permission("inv.part.create"));
      catalog.freeze();
      new MetaRoutes(catalog, checker, MESSAGES).register(routes);
    });
  }

  private static Map<String, Object> part(String code, String name) {
    Map<String, Object> row = new HashMap<>();
    row.put("id", 1L);
    row.put("company_id", 42L);
    row.put("version", 3L);
    row.put("code", code);
    row.put("name", name);
    row.put("note", "a note");
    return row;
  }

  private HttpResponse<String> get(String path, String permissions) throws IOException, InterruptedException {
    List<String> headers = new ArrayList<>(List.of(DevAuthFilter.USER_HEADER, "7", DevAuthFilter.COMPANY_HEADER,
        "42", DevAuthFilter.PERMISSIONS_HEADER, permissions));
    HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
        .headers(headers.toArray(String[]::new)).GET().build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> post(String path, String permissions, String body)
      throws IOException, InterruptedException {
    HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
        .headers(DevAuthFilter.USER_HEADER, "7", DevAuthFilter.COMPANY_HEADER, "42",
            DevAuthFilter.PERMISSIONS_HEADER, permissions, "Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(body)).build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private JsonNode ok(String path, String permissions) throws Exception {
    HttpResponse<String> r = get(path, permissions);
    assertEquals(200, r.statusCode(), r.body());
    return JSON.readTree(r.body());
  }

  // ---- _meta ----

  @Test
  void aRecordSaysWhatTheCallerMayDoWithItNow() throws Exception {
    start(part("L-1", "Pump"));

    JsonNode meta = ok("/parts/1", "inv.part.read, inv.part.update, inv.part.delete, inv.part.archive")
        .get("_meta");

    assertTrue(meta.get("can").get("update").asBoolean());
    // the permission is there, the rules say no
    assertFalse(meta.get("can").get("delete").asBoolean());
    // parts don't print (no EntityEndpoints.print)
    assertFalse(meta.get("can").get("print").asBoolean());
    assertEquals("[\"name\"]", meta.get("locked").toString());
    // the confirmation filled from the record, in the caller's language (French by default)
    assertEquals("[{\"name\":\"archive\",\"confirm\":\"Archiver la pièce L-1 ?\"}]", meta.get("actions").toString());
  }

  @Test
  void actionsNeedTheirPermissionAndTheirCondition() throws Exception {
    start(part("P-1", "Archived"));

    JsonNode withPermission = ok("/parts/1", "inv.part.read, inv.part.archive").get("_meta");
    JsonNode without = ok("/parts/1", "inv.part.read").get("_meta");

    assertEquals("[]", withPermission.get("actions").toString());
    assertEquals("[]", without.get("actions").toString());
    assertFalse(without.get("can").get("update").asBoolean());
    assertEquals("[]", without.get("locked").toString());
  }

  // ---- GET {path}/new ----

  @Test
  void aNewRecordStartsWithItsDefaults() throws Exception {
    start(part("P-1", "Pump"));

    JsonNode blank = ok("/parts/new", "inv.part.read, inv.part.create");

    // every readable field, at its default or null; the rules' unknown keys are ignored
    assertTrue(blank.has("code"));
    assertTrue(blank.get("code").isNull());
    assertEquals("new", blank.get("note").asText());
    assertFalse(blank.has("notAField"));
    assertTrue(blank.get("_meta").get("new").asBoolean());
  }

  @Test
  void aNewRecordNeedsTheCreatePermissionAndAResourceThatCreates() throws Exception {
    start(part("P-1", "Pump"));

    assertEquals(403, get("/parts/new", "inv.part.read").statusCode());
    // widgets are read-only: no create form
    assertEquals(404, get("/widgets/new", "widget.widget.read").statusCode());
  }

  // ---- actions in GET /meta ----

  @Test
  void metaDescribesTheActionsTheCallerMayRun() throws Exception {
    start(part("P-1", "Pump"));

    JsonNode actions = resource(ok(MetaRoutes.PATH, "inv.part.read, inv.part.create, inv.part.archive"), "part")
        .get("actions");
    JsonNode readerActions = resource(ok(MetaRoutes.PATH, "inv.part.read"), "part").get("actions");

    assertEquals(2, actions.size());
    JsonNode archive = actions.get(0);
    assertEquals("Archiver", archive.get("label").asText());
    assertEquals("record", archive.get("scope").asText());
    assertEquals("POST", archive.get("method").asText());
    assertEquals("/parts/{id}/archive", archive.get("path").asText());
    assertTrue(archive.get("confirm").asBoolean());
    JsonNode until = archive.get("params").get(0);
    assertEquals("until", until.get("name").asText());
    assertEquals("Archivée jusqu'au", until.get("label").asText());
    assertEquals("date", until.get("type").asText());
    assertTrue(until.get("required").asBoolean());
    // the client fills in the session's work date (§23.15 C13); the reason has no default
    assertEquals("workDate", until.get("default").asText());
    assertFalse(archive.get("params").get(1).has("default"));
    assertEquals(50, archive.get("params").get(1).get("maxLength").asInt());
    JsonNode bulk = archive.get("bulk");
    assertEquals("/parts/archive/bulk", bulk.get("path").asText());
    assertEquals(BulkActions.MAX_IDS, bulk.get("max").asInt());
    assertEquals("Archiver {count} pièces ?", bulk.get("confirm").asText());
    assertTrue(actions.get(1).get("bulk").isNull());
    assertEquals("/parts/import", actions.get(1).get("path").asText());
    assertEquals("resource", actions.get(1).get("scope").asText());
    assertEquals("[]", readerActions.toString());
  }

  @Test
  void everyActionTextIsCheckedInEveryLanguage() throws Exception {
    start(part("P-1", "Pump"));

    assertEquals(List.of(), catalog.missingLabels(MESSAGES));
    List<String> missing = catalog.missingLabels(Messages.empty());
    assertTrue(missing.contains("fr: part.action.archive.confirm"), missing.toString());
    assertTrue(missing.contains("en: part.action.import"), missing.toString());
    assertTrue(missing.contains("fr: part.action.archive.bulkConfirm"), missing.toString());
  }

  // ---- bulk actions (§23.15 B8) ----

  @Test
  void aBulkActionRunsEachIdOnItsOwnAndSaysHowEachWent() throws Exception {
    start(part("P-1", "Pump"));

    HttpResponse<String> r = post("/parts/archive/bulk", "inv.part.archive",
        "{\"ids\": [4, 2, 3, 1, 4], \"params\": {\"reason\": \"old\"}}");

    assertEquals(200, r.statusCode(), r.body());
    JsonNode body = JSON.readTree(r.body());
    // in the order sent, repeats dropped; a refusal or a failure doesn't stop the others
    assertEquals(List.of("4:old", "1:old"), archived);
    JsonNode results = body.get("results");
    assertEquals(4, results.size());
    assertEquals(4, results.get(0).get("id").asLong());
    assertTrue(results.get(0).get("ok").asBoolean());
    assertFalse(results.get(0).has("error"));
    JsonNode refused = results.get(1).get("error");
    assertFalse(results.get(1).get("ok").asBoolean());
    assertEquals("PART_IN_USE", refused.get("code").asText());
    assertEquals(409, refused.get("status").asInt());
    // translated as the single call would be (French by default)
    assertEquals("La pièce P-2 est utilisée", refused.get("detail").asText());
    assertEquals("Conflict", refused.get("title").asText());
    JsonNode failed = results.get(2).get("error");
    assertEquals("INTERNAL_ERROR", failed.get("code").asText());
    assertFalse(failed.get("detail").asText().contains("boom"));
    assertTrue(results.get(3).get("ok").asBoolean());
    assertEquals(2, body.get("summary").get("ok").asInt());
    assertEquals(2, body.get("summary").get("failed").asInt());
  }

  @Test
  void aBulkRequestIsRefusedWholeBeforeAnyWork() throws Exception {
    start(part("P-1", "Pump"));

    assertEquals(403, post("/parts/archive/bulk", "inv.part.read", "{\"ids\": [1]}").statusCode());
    assertEquals(422, post("/parts/archive/bulk", "inv.part.archive", "{\"ids\": []}").statusCode());
    assertEquals(422, post("/parts/archive/bulk", "inv.part.archive", "{\"ids\": [1, \"x\"]}").statusCode());
    assertEquals(422, post("/parts/archive/bulk", "inv.part.archive", "{\"ids\": [1], \"params\": 3}")
        .statusCode());
    assertEquals(400, post("/parts/archive/bulk", "inv.part.archive", "[1]").statusCode());
    StringBuilder tooMany = new StringBuilder("{\"ids\": [1");
    for (int i = 2; i <= BulkActions.MAX_IDS + 1; i++) {
      tooMany.append(',').append(i);
    }
    HttpResponse<String> r = post("/parts/archive/bulk", "inv.part.archive", tooMany.append("]}").toString());
    assertEquals(422, r.statusCode());
    assertTrue(r.body().contains("TOO_MANY_IDS"), r.body());
    assertEquals(List.of(), archived);
  }

  @Test
  void onlyADeclaredRecordActionRunsInBulk() {
    var catalog = new ResourceCatalog();
    catalog.enterModule("inventory");
    catalog.add("/parts", TestPart.DEF, "inv.part", Set.of(Action.READ));
    var undeclared = ResourceAction.onRecord("archive").post("/archive").permission("inv.part.archive");
    var onResource = ResourceAction.onResource("import").post("/import").permission("inv.part.create");
    catalog.action(TestPart.DEF, onResource);

    assertThrows(IllegalStateException.class, () -> catalog.bulk(TestPart.DEF, undeclared));
    assertThrows(IllegalStateException.class, () -> catalog.bulk(TestPart.DEF, onResource));
    // only a date defaults to the work date
    assertThrows(IllegalStateException.class, () -> ActionParam.string("x").defaultWorkDate());
    // {path}/{id}/bulk would shadow {path}{suffix}/bulk
    assertThrows(IllegalArgumentException.class, () -> ResourceAction.onRecord("x").post("/bulk"));
  }

  private static JsonNode resource(JsonNode meta, String key) {
    for (JsonNode r : meta.get("resources")) {
      if (r.get("key").asText().equals(key)) {
        return r;
      }
    }
    throw new AssertionError("no resource " + key);
  }
}
