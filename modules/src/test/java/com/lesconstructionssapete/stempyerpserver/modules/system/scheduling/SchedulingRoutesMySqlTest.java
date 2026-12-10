package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobType;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;

/**
 * The scheduler admin API over HTTP: the schedule and scheduleRun resources
 * (generic reads, /meta), permissions, the request company (the SYSTEM
 * company's schedules are the install-wide ones, F7c), validation, versions,
 * previews, runNow and history. The scheduler is not started: these tests are about what the API
 * stores (the engine has its own tests).
 *
 * Users: U1 administrator of ACME (every permission), U2 scheduling manager
 * of ACME (scheduler.schedule.read/manage/run only), U3 scheduling reader of ACME, U4
 * scheduling manager of OTHER, ROOT install administrator (SYSTEM's
 * ADMINISTRATOR, member of no working company).
 */
class SchedulingRoutesMySqlTest {

  private static final String PASSWORD = "correct horse battery";
  private static final long ACME = 2;
  private static final long OTHER = 3;
  private static final long U1 = 2;
  private static final long U2 = 3;
  private static final long U3 = 4;
  private static final long U4 = 5;
  private static final long ROOT = 6;

  /** Test job types: one company-only and protected by a permission, one for any scope with parameter rules. */
  static final class TestJobsModule implements ERPModule {
    @Override
    public String name() {
      return "test-jobs";
    }

    @Override
    public void registerEntities(EntityRegistry entityRegistry) {
    }

    @Override
    public void registerJobs(Scheduler scheduler, ServiceRegistry serviceRegistry) {
      scheduler.register(JobType.of("test.report", "Company report", ctx -> {
      }).withScope(JobType.Scope.COMPANY).withPermission("masterdata.product.update"));
      scheduler.register(JobType.of("test.any", "Anything", ctx -> {
      }).withParameters(p -> {
        if (p.has("days") && !p.get("days").isInt()) {
          throw ValidationFailedException.field("parameters.days", "INVALID_TYPE", "must be a whole number");
        }
      }));
    }
  }

  private static MySqlTestStack stack;
  private static String admin;
  private static String manager;
  private static String reader;
  private static String outsider;
  private static String root;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SchedulingRoutesMySqlTest.class, AuthSettings.defaults(),
        SchedulingRoutesMySqlTest::seed, List.of(new TestJobsModule()));
    for (String userNo : new String[] { "U1", "U2", "U3", "U4", "ROOT" }) {
      stack.users().setPassword(userNo, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    manager = stack.login("U2", PASSWORD);
    reader = stack.login("U3", PASSWORD);
    outsider = stack.login("U4", PASSWORD);
    root = stack.login("ROOT", PASSWORD);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(Statement st) throws SQLException {
    TestSeed seed = TestSeed.on(st);
    seed.company(ACME, "ACME", "description", "Acme Inc.").company(OTHER, "OTHER", "description", "Other Ltd.");
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Scheduling manager", ACME)
        .user(U3, "U3", "Scheduling reader", ACME).user(U4, "U4", "Other manager", OTHER);
    seed.member(U1, ACME).member(U2, ACME).member(U3, ACME).member(U4, OTHER);
    seed.role(ACME, 10, "SCHED_MANAGER", List.of("scheduler.schedule.read", "scheduler.schedule.manage",
        "scheduler.schedule.run"));
    seed.role(OTHER, 110, "SCHED_MANAGER", List.of("scheduler.schedule.read", "scheduler.schedule.manage",
        "scheduler.schedule.run"));
    seed.role(ACME, 11, "SCHED_READER", List.of("scheduler.schedule.read"));
    seed.administrator(U1, ACME).assign(U2, ACME, 10).assign(U3, ACME, 11).assign(U4, OTHER, 110);
    // SYSTEM's ADMINISTRATOR is the one the V2 migration seeds, id 1
    seed.user(ROOT, "ROOT", "Root", SystemActor.COMPANY_ID).member(ROOT, SystemActor.COMPANY_ID)
        .assign(ROOT, SystemActor.COMPANY_ID, 1);
  }

  // ---- helpers ----

  private static final String SCHEDULES = SchedulingController.PATH;
  private static final String RUNS = SchedulingController.RUNS_PATH;

  private static HttpResponse<String> call(String method, String path, String body, String token) throws Exception {
    long company = token.equals(outsider) ? OTHER : token.equals(root) ? SystemActor.COMPANY_ID : ACME;
    return stack.send(method, path, body, token, company);
  }

  private static JsonNode json(HttpResponse<String> r) throws Exception {
    return MySqlTestStack.json(r);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return r.body().isEmpty() ? null : json(r);
  }

  private static void rejected(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, json(r).get("code").asText(), r.body());
  }

  /** field:code of every error of a 422. */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out;
  }

  /** The generic QUERY's rows; {@code where} null: every row. */
  private static JsonNode query(String path, String where, String token) throws Exception {
    return ok(200, call("QUERY", path, "{\"limit\": 500" + (where == null ? "" : ", \"where\": " + where) + "}",
        token)).get("data");
  }

  private static String whereEquals(String field, Object value) {
    String v = value instanceof String text ? "\"" + text + "\"" : String.valueOf(value);
    return "{\"field\":\"" + field + "\",\"op\":\"equals\",\"value\":" + v + "}";
  }

  private static List<Long> ids(JsonNode rows) {
    List<Long> out = new ArrayList<>();
    rows.forEach(r -> out.add(r.get("id").asLong()));
    return out;
  }

  private static int counter;

  /** Creates a company CRON schedule of test.any as the manager; returns it. */
  private static JsonNode createCompanySchedule(String extraJson) throws Exception {
    String body = "{\"name\": \"Schedule " + (++counter) + "\", \"jobKey\": \"test.any\", \"scheduleType\": \"CRON\","
        + " \"cronExpression\": \"0 7 * * *\"" + (extraJson == null ? "" : ", " + extraJson) + "}";
    return ok(201, call("POST", SCHEDULES, body, manager));
  }

  /** Creates an install-wide schedule of {@code jobKey} as ROOT, in the SYSTEM company; returns it. */
  private static JsonNode createSystemSchedule(String jobKey) throws Exception {
    return ok(201, call("POST", SCHEDULES, "{\"name\": \"System " + (++counter) + "\", \"jobKey\": \""
        + jobKey + "\", \"scheduleType\": \"INTERVAL\", \"interval\": \"PT1H\"}", root));
  }

  /** The run-now action's runs of a schedule, newest first. */
  private static JsonNode runsOf(String path, long scheduleId, String token) throws Exception {
    return query(path, whereEquals("scheduleId", scheduleId), token);
  }

  private static void sql(String sql) throws SQLException {
    try (Connection c = stack.dataSource().getConnection(); Statement st = c.createStatement()) {
      st.execute(sql);
      c.commit();
    }
  }

  // ---- job types ----

  @Test
  void jobTypesShowScopeAndPermission() throws Exception {
    // a working company: the COMPANY and ANY jobs (the real ones are all SYSTEM)
    JsonNode types = ok(200, call("GET", "/scheduler/job-types", null, reader));
    assertEquals(List.of("test.any", "test.report"), keys(types));
    for (JsonNode t : types) {
      if (t.get("key").asText().equals("test.report")) {
        assertEquals("COMPANY", t.get("scope").asText());
        assertEquals("masterdata.product.update", t.get("permission").asText());
      }
    }
    // the SYSTEM company: the SYSTEM and ANY ones
    JsonNode system = ok(200, call("GET", "/scheduler/job-types", null, root));
    List<String> keys = keys(system);
    assertTrue(keys.containsAll(List.of("scheduler.prune-runs", "users.purge-expired-sessions", "test.any")),
        keys.toString());
    assertFalse(keys.contains("test.report"));
    for (JsonNode t : system) {
      if (t.get("key").asText().equals("scheduler.prune-runs")) {
        assertEquals("SYSTEM", t.get("scope").asText());
        assertEquals("30 3 * * *", t.get("defaultSchedule").get("expression").asText());
      }
    }
  }

  private static List<String> keys(JsonNode types) {
    List<String> keys = new ArrayList<>();
    types.forEach(t -> keys.add(t.get("key").asText()));
    return keys;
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

  private static List<String> values(JsonNode field) {
    List<String> out = new ArrayList<>();
    field.get("values").forEach(v -> out.add(v.get("value").asText()));
    return out;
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
  void metaDescribesTheSchedulesAsResources() throws Exception {
    JsonNode schedule = resource("schedule", reader);
    assertNotNull(schedule);
    assertEquals("Tâches planifiées", schedule.get("label").asText()); // ACME's language: French by default
    assertEquals("system.scheduling", schedule.get("module").asText());
    assertEquals(SCHEDULES, schedule.get("path").asText());
    assertEquals("{\"read\":true,\"create\":false,\"update\":false,\"delete\":false,\"history\":false,"
        + "\"print\":false}", schedule.get("can").toString());
    assertEquals(0, schedule.get("actions").size()); // a reader may not run
    for (JsonNode group : ok(200, call("GET", "/meta", null, reader)).get("menu")) {
      if (group.get("module").asText().equals("system.scheduling")) {
        assertEquals("Tâches planifiées", group.get("label").asText());
        assertEquals("[\"schedule\",\"scheduleRun\"]", group.get("resources").toString());
        assertEquals("[]", group.get("screens").toString()); // no screen any more
      }
    }

    // jobKey: every job type (which ones the company may schedule: /scheduler/job-types), named in the reader's
    // language
    JsonNode jobKey = field(schedule, "jobKey");
    assertEquals("enum", jobKey.get("type").asText());
    assertTrue(values(jobKey).containsAll(List.of("test.any", "test.report", "users.purge-expired-sessions")),
        values(jobKey).toString());
    assertEquals("Rapport de l'entreprise", label(jobKey, "test.report"));
    assertEquals("{\"create\":false,\"update\":false}", jobKey.get("writable").toString());
    // the cron expression and the interval follow the schedule type (§23.7)
    assertEquals("{\"field\":\"scheduleType\",\"values\":[\"CRON\"]}", field(schedule, "cronExpression")
        .get("visibleWhen").toString());
    assertEquals("{\"field\":\"scheduleType\",\"values\":[\"INTERVAL\"]}", field(schedule, "interval")
        .get("visibleWhen").toString());
    assertEquals("À heures fixes (cron)", label(field(schedule, "scheduleType"), "CRON"));
    assertEquals("json", field(schedule, "parameters").get("type").asText());
    assertEquals(20, field(schedule, "maxRetries").get("max").asInt());
    assertEquals("Prochaine exécution", field(schedule, "nextRunAt").get("label").asText());
    assertEquals("Nom", field(schedule, "name").get("label").asText()); // the shared field.name

    // the page: sections, the runs table (read from scheduleRun by scheduleId), the preview tab
    JsonNode layout = schedule.get("layout");
    assertEquals(5, layout.get("sections").size());
    JsonNode runs = layout.get("collections").get(0);
    assertEquals("Historique des exécutions", runs.get("label").asText());
    assertEquals("{\"resource\":\"scheduleRun\",\"field\":\"scheduleId\"}", runs.get("source").toString());
    JsonNode preview = layout.get("tabs").get(0);
    assertEquals("preview", preview.get("name").asText());
    assertTrue(preview.get("custom").asBoolean());
    assertEquals("Prochaines exécutions", preview.get("texts").get("nextRuns").asText());

    // the manager may write and run: runNow takes a JSON parameters object
    JsonNode managed = resource("schedule", manager);
    assertTrue(managed.get("can").get("create").asBoolean() && managed.get("can").get("delete").asBoolean());
    assertEquals("{\"create\":true,\"update\":false}", field(managed, "jobKey").get("writable").toString());
    assertEquals("{\"create\":true,\"update\":true}", field(managed, "cronExpression").get("writable").toString());
    assertEquals("{\"create\":false,\"update\":false}", field(managed, "nextRunAt").get("writable").toString());
    JsonNode runNow = managed.get("actions").get(0);
    assertEquals("runNow", runNow.get("name").asText());
    assertEquals("Exécuter maintenant", runNow.get("label").asText());
    assertEquals(SCHEDULES + "/{id}/run-now", runNow.get("path").asText());
    assertEquals("json", runNow.get("params").get(0).get("type").asText());

    // install-wide schedules: the same resource, in the SYSTEM company (English, its language)
    JsonNode system = resource("schedule", root);
    assertEquals(SCHEDULES, system.get("path").asText());
    assertEquals("Delete expired sessions", label(field(system, "jobKey"), "users.purge-expired-sessions"));
    assertEquals("scheduleRun", system.get("layout").get("collections").get(0).get("source")
        .get("resource").asText());
    assertNull(resource("systemSchedule", root)); // gone (F7c)

    // a run: read only; its stack trace only with scheduler.schedule.manage
    JsonNode run = resource("scheduleRun", reader);
    assertEquals(RUNS, run.get("path").asText());
    assertEquals("Exécution manuelle", label(field(run, "trigger"), "MANUAL"));
    assertEquals("Échouée", label(field(run, "status"), "FAILED"));
    assertEquals("schedule", field(run, "scheduleId").get("ref").asText());
    assertFalse(run.get("can").get("create").asBoolean());
    assertFalse(run.get("fields").toString().contains("\"errorDetail\""));
    assertEquals("Détails de l'erreur", field(resource("scheduleRun", admin), "errorDetail").get("label").asText());
  }

  @Test
  void eachScheduleSaysWhatTheCallerMayDoWithIt() throws Exception {
    JsonNode mine = createCompanySchedule(null);
    assertEquals("{\"can\":{\"update\":true,\"delete\":true,\"print\":false},\"locked\":[],"
        + "\"actions\":[{\"name\":\"runNow\","
        + "\"confirm\":\"Exécuter " + mine.get("name").asText() + " maintenant ? Elle agira en votre nom.\"}]}",
        mine.get("_meta").toString());
    long id = mine.get("id").asLong();
    assertEquals("{\"can\":{\"update\":false,\"delete\":false,\"print\":false},\"locked\":[],\"actions\":[]}",
        ok(200, call("GET", SCHEDULES + "/" + id, null, reader)).get("_meta").toString());

    // a job with a permission of its own (test.report: masterdata.product.update) the manager doesn't hold
    JsonNode report = ok(201, call("POST", SCHEDULES, "{\"name\": \"Report " + (++counter)
        + "\", \"jobKey\": \"test.report\", \"scheduleType\": \"INTERVAL\", \"interval\": \"PT1H\"}", admin));
    JsonNode asManager = ok(200, call("GET", SCHEDULES + "/" + report.get("id").asLong(), null, manager));
    assertEquals("{\"can\":{\"update\":false,\"delete\":false,\"print\":false},\"locked\":[],\"actions\":[]}",
        asManager.get("_meta").toString());
    rejected(403, "PERMISSION_DENIED", call("POST", SCHEDULES + "/" + report.get("id").asLong() + "/run-now",
        null, manager)); // what _meta says is what the route does

    // install-wide: runNow with scheduler.system.manage
    JsonNode system = createSystemSchedule("users.purge-expired-sessions");
    assertEquals("runNow", system.get("_meta").get("actions").get(0).get("name").asText());
  }

  // ---- create ----

  @Test
  void createFillsDefaultsAndReturnsTheSchedule() throws Exception {
    var r = call("POST", SCHEDULES, """
        {"name": "Nightly report", "jobKey": "test.any", "scheduleType": "CRON", "cronExpression": "0 7 * * MON-FRI",
         "parameters": {"days": 7}, "maxRetries": 2}""", manager);
    JsonNode s = ok(201, r);
    assertEquals(SCHEDULES + "/" + s.get("id").asLong(), r.headers().firstValue("Location").orElseThrow());
    assertEquals(0, s.get("version").asInt());
    assertEquals("America/Toronto", s.get("timeZone").asText());
    assertTrue(s.get("isEnabled").asBoolean());
    assertEquals("FIRE_ONCE", s.get("misfirePolicy").asText());
    assertEquals(300, s.get("misfireThresholdSeconds").asInt());
    assertEquals(2, s.get("maxRetries").asInt());
    assertEquals(7, s.get("parameters").get("days").asInt()); // JSON, not a string
    assertEquals(U2, s.get("createdBy").asLong());
    assertTrue(s.get("runningOn").isNull());
    assertFalse(s.has("companyId"));

    // GET /new: the same defaults, for the form
    JsonNode fresh = ok(200, call("GET", SCHEDULES + "/new", null, manager));
    assertEquals("America/Toronto", fresh.get("timeZone").asText());
    assertEquals(60, fresh.get("retryBackoffSeconds").asInt());
  }

  @Test
  void aNewScheduleWithoutTimingTakesItsJobsDefault() throws Exception {
    // users.purge-expired-sessions comes with "15 * * * *" in America/Toronto
    JsonNode s = ok(201, call("POST", SCHEDULES, "{\"name\": \"Purge " + (++counter)
        + "\", \"jobKey\": \"users.purge-expired-sessions\"}", root));
    assertEquals("CRON", s.get("scheduleType").asText());
    assertEquals("15 * * * *", s.get("cronExpression").asText());
    assertEquals("America/Toronto", s.get("timeZone").asText());
    // any timing given is the body's own
    JsonNode own = ok(201, call("POST", SCHEDULES, "{\"name\": \"Purge " + (++counter)
        + "\", \"jobKey\": \"users.purge-expired-sessions\", \"scheduleType\": \"INTERVAL\", \"interval\": \"PT6H\"}",
        root));
    assertEquals("PT6H", own.get("interval").asText());
    assertTrue(own.get("cronExpression").isNull());
    // a job without a default schedule needs one
    assertEquals(List.of("scheduleType:REQUIRED"), errors(call("POST", SCHEDULES,
        "{\"name\": \"x\", \"jobKey\": \"test.any\"}", manager)));
  }

  @Test
  void createReportsEveryProblemAtOnce() throws Exception {
    var r = call("POST", SCHEDULES, """
        {"jobKey": "test.any", "scheduleType": "CRON", "cronExpression": "0 25 * * *", "interval": "PT1H",
         "timeZone": "Mars/Olympus", "maxRetries": 99, "startAt": "tomorrow", "id": 5, "scope": "SYSTEM"}""",
        manager);
    assertEquals(List.of("maxRetries:OUT_OF_RANGE", "startAt:INVALID_FORMAT", "id:READ_ONLY", "scope:UNKNOWN_FIELD",
        "name:REQUIRED", "interval:NOT_ALLOWED", "cronExpression:INVALID_CRON", "timeZone:INVALID_TIME_ZONE"),
        errors(r));
  }

  @Test
  void createChecksTheJobType() throws Exception {
    assertEquals(List.of("jobKey:UNKNOWN_JOB"), errors(call("POST", SCHEDULES,
        "{\"name\": \"x\", \"jobKey\": \"no.such-job\", \"scheduleType\": \"CRON\", \"cronExpression\": \"@daily\"}",
        manager)));
    // a SYSTEM-only job cannot be scheduled for a working company, nor a COMPANY-only one in the SYSTEM company
    assertEquals(List.of("jobKey:NOT_ALLOWED_FOR_JOB"), errors(call("POST", SCHEDULES,
        "{\"name\": \"x\", \"jobKey\": \"users.purge-expired-sessions\", \"scheduleType\": \"CRON\","
            + " \"cronExpression\": \"@daily\"}", manager)));
    assertEquals(List.of("jobKey:NOT_ALLOWED_FOR_JOB"), errors(call("POST", SCHEDULES,
        "{\"name\": \"x\", \"jobKey\": \"test.report\", \"scheduleType\": \"CRON\", \"cronExpression\": \"@daily\"}",
        root)));
    // the job type's own parameter rules
    assertEquals(List.of("parameters.days:INVALID_TYPE"), errors(call("POST", SCHEDULES,
        "{\"name\": \"x\", \"jobKey\": \"test.any\", \"scheduleType\": \"CRON\", \"cronExpression\": \"@daily\","
            + " \"parameters\": {\"days\": \"seven\"}}", manager)));
    assertEquals(List.of("parameters:INVALID_TYPE"), errors(call("POST", SCHEDULES,
        "{\"name\": \"x\", \"jobKey\": \"test.any\", \"scheduleType\": \"CRON\", \"cronExpression\": \"@daily\","
            + " \"parameters\": \"days=7\"}", manager)));
  }

  @Test
  void aJobsOwnPermissionIsRequiredToScheduleIt() throws Exception {
    String body = "{\"name\": \"Report " + (++counter) + "\", \"jobKey\": \"test.report\", \"scheduleType\": \"CRON\","
        + " \"cronExpression\": \"@daily\"}";
    rejected(403, "PERMISSION_DENIED", call("POST", SCHEDULES, body, manager)); // lacks product.update
    ok(201, call("POST", SCHEDULES, body, admin));
  }

  @Test
  void namesAreUniquePerCompany() throws Exception {
    JsonNode s = createCompanySchedule(null);
    String body = "{\"name\": \"" + s.get("name").asText() + "\", \"jobKey\": \"test.any\", \"scheduleType\": \"CRON\","
        + " \"cronExpression\": \"@daily\"}";
    assertEquals(List.of("name:ALREADY_EXISTS"), errors(call("POST", SCHEDULES, body, manager)));
    ok(201, call("POST", SCHEDULES, body, outsider)); // another company may use it
    ok(201, call("POST", SCHEDULES, body, root)); // and so may the SYSTEM company
  }

  // ---- who sees what ----

  @Test
  void systemSchedulesAreTheSystemCompanys() throws Exception {
    long system = createSystemSchedule("test.any").get("id").asLong();
    long company = createCompanySchedule(null).get("id").asLong();

    // a working company never sees them, whatever it holds (ACME's administrator holds everything there)
    for (String token : List.of(manager, admin)) {
      assertFalse(ids(query(SCHEDULES, null, token)).contains(system));
      rejected(404, "NOT_FOUND", call("GET", SCHEDULES + "/" + system, null, token));
      rejected(404, "NOT_FOUND", call("PATCH", SCHEDULES + "/" + system, "{\"version\": 0, \"isEnabled\": false}",
          token));
      rejected(404, "NOT_FOUND", call("POST", SCHEDULES + "/" + system + "/run-now", null, token));
    }
    assertTrue(ids(query(SCHEDULES, null, admin)).contains(company));

    // the SYSTEM company sees its own only
    assertTrue(ids(query(SCHEDULES, null, root)).contains(system));
    assertFalse(ids(query(SCHEDULES, null, root)).contains(company));
    rejected(404, "NOT_FOUND", call("GET", SCHEDULES + "/" + company, null, root));
    rejected(404, "NOT_FOUND", call("POST", SCHEDULES + "/" + company + "/run-now", null, root));
    rejected(404, "NOT_FOUND", call("DELETE", SCHEDULES + "/" + company + "?version=0", null, root));
    // the count and the export go through the same filter
    assertEquals(query(SCHEDULES, null, root).size(),
        ok(200, call("QUERY", SCHEDULES + "/count", "{}", root)).get("count").asInt());
    // the old install-wide routes are gone
    assertEquals(404, call("QUERY", "/scheduler/system-schedules", "{}", root).statusCode());
  }

  @Test
  void otherCompaniesSchedulesDoNotExist() throws Exception {
    long id = createCompanySchedule(null).get("id").asLong();
    rejected(404, "NOT_FOUND", call("GET", SCHEDULES + "/" + id, null, outsider));
    rejected(404, "NOT_FOUND", call("POST", SCHEDULES + "/" + id + "/run-now", null, outsider));
    rejected(404, "NOT_FOUND", call("GET", SCHEDULES + "/" + id + "/preview", null, outsider));
    assertFalse(ids(query(SCHEDULES, null, outsider)).contains(id));
  }

  @Test
  void readersCanReadButNotChangeOrRun() throws Exception {
    JsonNode s = createCompanySchedule(null);
    long id = s.get("id").asLong();
    ok(200, call("GET", SCHEDULES + "/" + id, null, reader));
    rejected(403, "PERMISSION_DENIED", call("PATCH", SCHEDULES + "/" + id,
        "{\"version\": 0, \"isEnabled\": false}", reader));
    rejected(403, "PERMISSION_DENIED", call("POST", SCHEDULES + "/" + id + "/run-now", null, reader));
    rejected(403, "PERMISSION_DENIED", call("DELETE", SCHEDULES + "/" + id + "?version=0", null, reader));
  }

  // ---- change and delete ----

  @Test
  void patchNeedsTheCurrentVersionAndKeepsWhatIsNotSent() throws Exception {
    long id = createCompanySchedule("\"description\": \"keep me\"").get("id").asLong();
    String path = SCHEDULES + "/" + id;

    assertEquals(List.of("version:REQUIRED"), errors(call("PATCH", path, "{\"isEnabled\": false}", manager)));
    rejected(409, "VERSION_CONFLICT", call("PATCH", path, "{\"version\": 7, \"isEnabled\": false}", manager));

    JsonNode changed = ok(200, call("PATCH", path,
        "{\"version\": 0, \"cronExpression\": \"*/30 * * * *\", \"timeoutSeconds\": 120}", manager));
    assertEquals(1, changed.get("version").asInt());
    assertEquals("*/30 * * * *", changed.get("cronExpression").asText());
    assertEquals(120, changed.get("timeoutSeconds").asInt());
    assertEquals("keep me", changed.get("description").asText());

    // switching kind: the expression the new kind doesn't use is cleared when left out, refused when sent
    assertEquals(List.of("cronExpression:NOT_ALLOWED"), errors(call("PATCH", path,
        "{\"version\": 1, \"scheduleType\": \"INTERVAL\", \"interval\": \"PT15M\","
            + " \"cronExpression\": \"*/30 * * * *\"}", manager)));
    JsonNode interval = ok(200, call("PATCH", path,
        "{\"version\": 1, \"scheduleType\": \"INTERVAL\", \"interval\": \"PT15M\","
            + " \"description\": null, \"timeoutSeconds\": null}", manager));
    assertEquals("INTERVAL", interval.get("scheduleType").asText());
    assertTrue(interval.get("cronExpression").isNull());
    assertTrue(interval.get("description").isNull());
    assertTrue(interval.get("timeoutSeconds").isNull());
    // and back: the interval goes, an explicit null is still fine
    JsonNode cron = ok(200, call("PATCH", path, "{\"version\": 2, \"scheduleType\": \"CRON\","
        + " \"cronExpression\": \"0 6 * * *\", \"interval\": null}", manager));
    assertTrue(cron.get("interval").isNull());

    // the job is set on create only; the scope is the resource's
    assertEquals(List.of("jobKey:READ_ONLY"), errors(call("PATCH", path,
        "{\"version\": 3, \"jobKey\": \"test.report\"}", manager)));
    assertEquals(List.of("scope:UNKNOWN_FIELD"), errors(call("PATCH", path, "{\"version\": 3, \"scope\": \"SYSTEM\"}",
        manager)));
    assertEquals(List.of("endAt:BEFORE_START"), errors(call("PATCH", path, "{\"version\": 3,"
        + " \"startAt\": \"2027-01-02T00:00:00Z\", \"endAt\": \"2027-01-01T00:00:00Z\"}", manager)));
    // a 409 carries the schedule as it is now
    JsonNode conflict = json(call("PATCH", path, "{\"version\": 0, \"isEnabled\": false}", manager));
    assertEquals(3, conflict.get("current").get("version").asInt(), conflict.toString());
  }

  @Test
  void deleteIsVersionedAndEndsQueuedRuns() throws Exception {
    long id = createCompanySchedule(null).get("id").asLong();
    String path = SCHEDULES + "/" + id;
    ok(200, call("POST", path + "/run-now", null, manager));
    long runId = runsOf(RUNS, id, manager).get(0).get("id").asLong();

    assertEquals(List.of("version:REQUIRED"), errors(call("DELETE", path, null, manager)));
    rejected(409, "VERSION_CONFLICT", call("DELETE", path + "?version=3", null, manager));
    ok(204, call("DELETE", path + "?version=0", null, manager));

    rejected(404, "NOT_FOUND", call("GET", path, null, manager));
    JsonNode run = ok(200, call("GET", RUNS + "/" + runId, null, manager)); // runs outlive their schedule
    assertEquals("SKIPPED", run.get("status").asText());
    assertEquals("Schedule deleted before the run started", run.get("errorMessage").asText());
  }

  // ---- audit ----

  @Test
  void changesAreAuditedAndShownInTheHistory() throws Exception {
    long id = createCompanySchedule("\"description\": \"keep me\"").get("id").asLong();
    String path = SCHEDULES + "/" + id;
    // description is resent unchanged: only isEnabled and timeoutSeconds change
    ok(200, call("PATCH", path, "{\"version\": 0, \"description\": \"keep me\", \"isEnabled\": false,"
        + " \"timeoutSeconds\": 120}", manager));

    rejected(403, "PERMISSION_DENIED", call("GET", path + "/history", null, manager)); // no audit.history.read

    JsonNode items = ok(200, call("GET", path + "/history", null, admin)).get("data");
    assertEquals(2, items.size());
    JsonNode updated = items.get(0);
    assertEquals("UPDATED", updated.get("action").asText());
    assertEquals("Scheduling manager", updated.get("user").get("name").asText());
    JsonNode changes = updated.get("changes");
    assertEquals(List.of("isEnabled", "timeoutSeconds"), fieldNames(changes)); // API names, only real changes
    assertTrue(changes.get("isEnabled").get("old").asBoolean());
    assertEquals(120, changes.get("timeoutSeconds").get("new").asInt());
    JsonNode created = items.get(1);
    assertEquals("CREATED", created.get("action").asText());
    assertEquals("test.any", created.get("changes").get("jobKey").get("new").asText());
    assertTrue(created.get("changes").get("jobKey").get("old").isNull());

    ok(204, call("DELETE", path + "?version=1", null, manager));
    AuditLog audit = stack.services().get(AuditLog.class);
    var uow = new UnitOfWorkFactory(stack.dataSource());
    assertEquals("DELETED", uow.executeReadOnly(u -> audit.history(u, "schedule", id, ACME, 1, 0)).getFirst().action());
  }

  @Test
  void systemSchedulesAreAuditedInTheSystemCompany() throws Exception {
    long id = createSystemSchedule("test.any").get("id").asLong();
    ok(200, call("PATCH", SCHEDULES + "/" + id, "{\"version\": 0, \"maxRetries\": 3}", root));

    JsonNode items = ok(200, call("GET", SCHEDULES + "/" + id + "/history", null, root)).get("data");
    assertEquals(List.of("UPDATED", "CREATED"), List.of(items.get(0).get("action").asText(),
        items.get(1).get("action").asText()));
    AuditLog audit = stack.services().get(AuditLog.class);
    var uow = new UnitOfWorkFactory(stack.dataSource());
    assertEquals(2, uow.executeReadOnly(u -> audit.history(u, "schedule", id, SystemActor.COMPANY_ID, 10, 0))
        .size());
    // a working company finds no history of it
    assertEquals(0, ok(200, call("GET", SCHEDULES + "/" + id + "/history", null, admin)).get("data").size());
  }

  private static List<String> fieldNames(JsonNode node) {
    List<String> out = new ArrayList<>();
    node.fieldNames().forEachRemaining(out::add);
    return out;
  }

  // ---- previews ----

  @Test
  void previewOfASavedSchedule() throws Exception {
    long id = createCompanySchedule(null).get("id").asLong(); // 07:00 America/Toronto
    JsonNode p = ok(200, call("GET", SCHEDULES + "/" + id + "/preview?count=3", null, reader));
    assertEquals("America/Toronto", p.get("timeZone").asText());
    assertEquals(3, p.get("times").size());
    p.get("times").forEach(t -> assertTrue(t.get("local").asText().matches(".*T07:00-0[45]:00"), t.toString()));
    rejected(400, "INVALID_PARAMETER", call("GET", SCHEDULES + "/" + id + "/preview?count=500", null, reader));

    long system = createSystemSchedule("test.any").get("id").asLong(); // every hour
    assertEquals(2, ok(200, call("GET", SCHEDULES + "/" + system + "/preview?count=2", null, root))
        .get("times").size());
    rejected(404, "NOT_FOUND", call("GET", SCHEDULES + "/" + system + "/preview", null, admin));
  }

  @Test
  void previewOfAnUnsavedSchedule() throws Exception {
    JsonNode p = ok(200, call("POST", "/scheduler/preview", """
        {"scheduleType": "INTERVAL", "interval": "PT15M", "startAt": "2030-01-01T10:00:00Z",
         "endAt": "2030-01-01T10:30:00Z", "count": 10}""", manager));
    List<String> at = new ArrayList<>();
    p.get("times").forEach(t -> at.add(t.get("at").asText()));
    assertEquals(List.of("2030-01-01T10:00:00Z", "2030-01-01T10:15:00Z", "2030-01-01T10:30:00Z"), at);

    assertEquals(List.of("cronExpression:INVALID_CRON"), errors(call("POST", "/scheduler/preview",
        "{\"scheduleType\": \"CRON\", \"cronExpression\": \"0 0 30 2 *\"}", manager)));
    rejected(403, "PERMISSION_DENIED", call("POST", "/scheduler/preview",
        "{\"scheduleType\": \"CRON\", \"cronExpression\": \"@daily\"}", reader));
  }

  // ---- runNow and the runs ----

  @Test
  void runNowQueuesARunActingAsTheCaller() throws Exception {
    long id = createCompanySchedule("\"isEnabled\": false").get("id").asLong(); // disabled: still runnable by hand
    JsonNode schedule = ok(200, call("POST", SCHEDULES + "/" + id + "/run-now", "{\"parameters\": {\"days\": 3}}",
        manager));
    assertEquals(id, schedule.get("id").asLong()); // the schedule as GET shows it
    assertEquals(0, schedule.get("version").asInt()); // a run is not a change

    JsonNode runs = runsOf(RUNS, id, reader);
    assertEquals(1, runs.size());
    JsonNode run = runs.get(0);
    assertEquals("QUEUED", run.get("status").asText());
    assertEquals("MANUAL", run.get("trigger").asText());
    assertEquals(U2, run.get("requestedBy").asLong());
    assertEquals(3, run.get("parametersOverride").get("days").asInt());
    assertEquals("test.any", run.get("jobKey").asText());
    // one run, to follow it after runNow; its user named for whoever may read users
    JsonNode one = ok(200, call("GET", RUNS + "/" + run.get("id").asLong(), null, admin));
    assertEquals("QUEUED", one.get("status").asText());
    assertEquals("U2", one.get("_refs").get("requestedBy").get("title").asText()); // a user is called by its number
    assertEquals(schedule.get("name").asText(), one.get("_refs").get("scheduleId").get("title").asText());

    rejected(409, "RUN_ALREADY_QUEUED", call("POST", SCHEDULES + "/" + id + "/run-now", "{}", manager));
    // filtered by status and trigger like any list
    assertEquals(1, query(RUNS, "{\"and\": [" + whereEquals("scheduleId", id) + ", " + whereEquals("status", "QUEUED")
        + ", " + whereEquals("trigger", "MANUAL") + "]}", reader).size());
  }

  @Test
  void runNowChecksTheBodyAndTheJob() throws Exception {
    long id = createCompanySchedule(null).get("id").asLong();
    String path = SCHEDULES + "/" + id + "/run-now";
    assertEquals(List.of("parameters.days:INVALID_TYPE"), errors(call("POST", path,
        "{\"parameters\": {\"days\": \"x\"}}", manager)));
    assertEquals(List.of("parameters:INVALID_TYPE"), errors(call("POST", path, "{\"parameters\": [1]}", manager)));
    assertEquals(List.of("when:UNKNOWN_FIELD"), errors(call("POST", path, "{\"when\": \"now\"}", manager)));

    sql("UPDATE scheduled_jobs SET job_key = 'gone.job' WHERE id = " + id); // e.g. an older server's job
    assertEquals(List.of("jobKey:UNKNOWN_JOB"), errors(call("POST", path, null, manager)));
    JsonNode gone = ok(200, call("GET", SCHEDULES + "/" + id, null, manager)); // still read as it is
    assertEquals("gone.job", gone.get("jobKey").asText());
    assertEquals("[]", gone.get("_meta").get("actions").toString()); // no runNow for a job this server lacks
  }

  @Test
  void systemRunsAreTheSystemCompanysAndStackTracesAreForManagers() throws Exception {
    long system = createSystemSchedule("users.purge-expired-sessions").get("id").asLong();
    ok(200, call("POST", SCHEDULES + "/" + system + "/run-now", null, root));
    long systemRun = runsOf(RUNS, system, root).get(0).get("id").asLong();
    // install-wide runs are the SYSTEM company's: not among a working company's
    assertTrue(runsOf(RUNS, system, admin).isEmpty());
    rejected(404, "NOT_FOUND", call("GET", RUNS + "/" + systemRun, null, admin));
    assertEquals("MANUAL", ok(200, call("GET", RUNS + "/" + systemRun, null, root)).get("trigger").asText());

    long companyId = createCompanySchedule(null).get("id").asLong();
    ok(200, call("POST", SCHEDULES + "/" + companyId + "/run-now", null, manager));
    long failed = runsOf(RUNS, companyId, manager).get(0).get("id").asLong();
    assertTrue(runsOf(RUNS, companyId, root).isEmpty());
    sql("UPDATE scheduled_job_runs SET status = 'FAILED', error_message = 'boom', error_detail = 'at Foo.bar()'"
        + " WHERE id = " + failed);
    sql("UPDATE scheduled_jobs SET last_status = 'FAILED' WHERE id = " + companyId);
    assertEquals("FAILED", ok(200, call("GET", SCHEDULES + "/" + companyId, null, manager)).get("lastStatus")
        .asText());
    JsonNode failedRun = ok(200, call("GET", RUNS + "/" + failed, null, reader));
    assertEquals("boom", failedRun.get("errorMessage").asText());
    assertFalse(failedRun.has("errorDetail")); // stack traces are for whoever manages the schedules
    assertEquals("at Foo.bar()", ok(200, call("GET", RUNS + "/" + failed, null, manager)).get("errorDetail")
        .asText());
  }

  @Test
  void runsAreReadOnly() throws Exception {
    long id = createCompanySchedule(null).get("id").asLong();
    ok(200, call("POST", SCHEDULES + "/" + id + "/run-now", null, manager));
    long run = runsOf(RUNS, id, manager).get(0).get("id").asLong();
    assertEquals(404, call("PATCH", RUNS + "/" + run, "{\"status\": \"FAILED\"}", admin).statusCode()); // no route
    assertEquals(404, call("POST", RUNS, "{}", admin).statusCode());
    assertFalse(resource("scheduleRun", admin).get("can").get("update").asBoolean());
  }

  @Test
  void badQueriesAreRefused() throws Exception {
    assertEquals(List.of("status:INVALID_VALUE"), errors(call("QUERY", RUNS,
        "{\"where\": " + whereEquals("status", "LOST") + "}", reader)));
    assertEquals(422, call("QUERY", SCHEDULES, "{\"where\": " + whereEquals("parameters", "x") + "}", reader)
        .statusCode()); // a JSON field: isNull only
    rejected(404, "NOT_FOUND", call("GET", SCHEDULES + "/abc", null, reader));
  }
}
