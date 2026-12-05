package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
 * The scheduler admin API over HTTP: permissions and scopes, validation,
 * versions, previews, manual runs and history. The scheduler is not started:
 * these tests are about what the API stores (the engine has its own tests).
 *
 * Users: U1 administrator of ACME (every permission), U2 scheduling manager
 * of ACME (scheduler.schedule.read/manage/run only), U3 scheduling reader of ACME, U4
 * scheduling manager of OTHER.
 */
class SchedulingRoutesMySqlTest {

  private static final String PASSWORD = "correct horse battery";
  private static final long ACME = 1;
  private static final long OTHER = 2;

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

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SchedulingRoutesMySqlTest.class, AuthSettings.defaults(),
        SchedulingRoutesMySqlTest::seed, List.of(new TestJobsModule()));
    for (String userNo : new String[] { "U1", "U2", "U3", "U4" }) {
      stack.users().setPassword(userNo, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    manager = stack.login("U2", PASSWORD);
    reader = stack.login("U3", PASSWORD);
    outsider = stack.login("U4", PASSWORD);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(Statement st) throws SQLException {
    st.execute("INSERT INTO companies (id, code, description, is_enabled) VALUES"
        + " (1, 'ACME', 'Acme Inc.', TRUE), (2, 'OTHER', 'Other Ltd.', TRUE)");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by) VALUES
          (1, 1, 'U1', 'Admin', 1, 1),
          (2, 1, 'U2', 'Scheduling manager', 1, 1),
          (3, 1, 'U3', 'Scheduling reader', 1, 1),
          (4, 2, 'U4', 'Other manager', 1, 1)""");
    st.execute("INSERT INTO user_companies (user_id, company_id) VALUES (1, 1), (2, 1), (3, 1), (4, 2)");
    st.execute("INSERT INTO roles (id, code, name) VALUES (10, 'SCHED_MANAGER', 'Manager'), (11, 'SCHED_READER', 'Reader')");
    st.execute("""
        INSERT INTO role_permissions (role_id, permission) VALUES
          (10, 'scheduler.schedule.read'), (10, 'scheduler.schedule.manage'), (10, 'scheduler.schedule.run'), (11, 'scheduler.schedule.read')""");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id)
        SELECT 1, 1, id FROM roles WHERE code = 'ADMINISTRATOR'""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id) VALUES (2, 1, 10), (3, 1, 11), (4, 2, 10)");
  }

  // ---- helpers ----

  private static HttpResponse<String> call(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token, token.equals(outsider) ? OTHER : ACME);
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

  private static int counter;

  /** Creates a company CRON schedule of test.any as the manager; returns it. */
  private static JsonNode createCompanySchedule(String extraJson) throws Exception {
    String body = "{\"name\": \"Schedule " + (++counter) + "\", \"jobKey\": \"test.any\", \"scheduleType\": \"CRON\","
        + " \"cronExpression\": \"0 7 * * *\"" + (extraJson == null ? "" : ", " + extraJson) + "}";
    return ok(201, call("POST", "/scheduler/schedules", body, manager));
  }

  private static long systemScheduleId(String jobKey) throws Exception {
    for (JsonNode s : ok(200, call("GET", "/scheduler/schedules?scope=SYSTEM", null, admin)).get("data")) {
      if (s.get("jobKey").asText().equals(jobKey)) {
        return s.get("id").asLong();
      }
    }
    // the scheduler is not started, so default schedules are not seeded: make one
    return ok(201, call("POST", "/scheduler/schedules", "{\"name\": \"Purge " + jobKey + "\", \"jobKey\": \""
        + jobKey + "\", \"scope\": \"SYSTEM\", \"scheduleType\": \"INTERVAL\", \"interval\": \"PT1H\"}", admin))
        .get("id").asLong();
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
    JsonNode types = ok(200, call("GET", "/scheduler/job-types", null, reader));
    List<String> keys = new ArrayList<>();
    types.forEach(t -> keys.add(t.get("key").asText()));
    assertTrue(keys.containsAll(List.of("scheduler.prune-runs", "users.purge-expired-sessions", "test.any",
        "test.report")), keys.toString());
    for (JsonNode t : types) {
      if (t.get("key").asText().equals("test.report")) {
        assertEquals("COMPANY", t.get("scope").asText());
        assertEquals("masterdata.product.update", t.get("permission").asText());
      }
      if (t.get("key").asText().equals("scheduler.prune-runs")) {
        assertEquals("SYSTEM", t.get("scope").asText());
        assertEquals("30 3 * * *", t.get("defaultSchedule").get("expression").asText());
      }
    }
  }

  // ---- the client's screen (§23.12) ----

  private static JsonNode schedulerScreen(String token) throws Exception {
    for (JsonNode screen : ok(200, call("GET", "/meta", null, token)).get("screens")) {
      if (screen.get("key").asText().equals("schedule")) {
        return screen;
      }
    }
    return null;
  }

  @Test
  void metaDescribesTheSchedulerScreen() throws Exception {
    JsonNode screen = schedulerScreen(reader);
    assertNotNull(screen);
    assertEquals("Tâches planifiées", screen.get("label").asText()); // ACME's language: French by default
    assertEquals("system.scheduling", screen.get("module").asText());
    assertEquals("/scheduler", screen.get("path").asText());
    assertEquals("{\"manage\":false,\"run\":false,\"system\":false,\"history\":false}",
        screen.get("can").toString());
    assertEquals("Prochaine exécution", screen.get("texts").get("nextRunAt").asText());
    assertEquals("Nom", screen.get("texts").get("name").asText()); // the shared field.name
    assertEquals("Échouée", value(screen, "status", "FAILED"));
    assertEquals("Exécution manuelle", value(screen, "trigger", "MANUAL"));
    // every registered job type is named, the platform's, the modules' and these tests' own
    assertEquals("Supprimer les sessions expirées", value(screen, "job", "users.purge-expired-sessions"));
    assertEquals("Supprimer les anciennes exécutions planifiées", value(screen, "job", "scheduler.prune-runs"));
    assertEquals("Rapport de l'entreprise", value(screen, "job", "test.report"));
    for (JsonNode group : ok(200, call("GET", "/meta", null, reader)).get("menu")) {
      if (group.get("module").asText().equals("system.scheduling")) {
        assertEquals("Tâches planifiées", group.get("label").asText());
        assertEquals("[\"schedule\"]", group.get("screens").toString());
      }
    }

    // the fields, as the form checks them: read-only for a reader
    JsonNode schedule = field(screen, "schedule", "cronExpression");
    assertEquals("string", schedule.get("type").asText());
    assertEquals("{\"field\":\"scheduleType\",\"values\":[\"CRON\"]}", schedule.get("visibleWhen").toString());
    assertEquals("{\"create\":false,\"update\":false}", schedule.get("writable").toString());
    assertEquals("Supprimer les sessions expirées", label(field(screen, "schedule", "jobKey"), "users.purge-expired-sessions"));
    assertEquals("json", field(screen, "schedule", "parameters").get("type").asText());
    assertEquals(20, field(screen, "schedule", "maxRetries").get("max").asInt());
    assertEquals("Prochaine exécution", field(screen, "schedule", "nextRunAt").get("label").asText());
    assertEquals("timestamp", field(screen, "run", "scheduledFor").get("type").asText());
    assertEquals("enum", field(screen, "jobType", "scope").get("type").asText());
    assertEquals(3, field(screen, "jobType", "scope").get("values").size()); // jobScope: SYSTEM, COMPANY, ANY
    // writable for the manager; the scope only when creating
    JsonNode managerScreen = schedulerScreen(manager);
    assertEquals("{\"create\":true,\"update\":true}",
        field(managerScreen, "schedule", "cronExpression").get("writable").toString());
    assertEquals("{\"create\":true,\"update\":false}",
        field(managerScreen, "schedule", "scope").get("writable").toString());
    assertEquals("{\"create\":false,\"update\":false}",
        field(managerScreen, "schedule", "nextRunAt").get("writable").toString());
    assertTrue(field(managerScreen, "runNow", "parameters").get("writable").get("create").asBoolean());

    JsonNode managed = schedulerScreen(manager).get("can");
    assertTrue(managed.get("manage").asBoolean() && managed.get("run").asBoolean());
    assertFalse(managed.get("system").asBoolean());
    JsonNode administered = schedulerScreen(admin).get("can");
    assertTrue(administered.get("system").asBoolean() && administered.get("history").asBoolean());
  }

  private static JsonNode field(JsonNode screen, String group, String name) {
    for (JsonNode f : screen.get("fields").get(group)) {
      if (f.get("name").asText().equals(name)) {
        return f;
      }
    }
    throw new AssertionError("no field " + group + "." + name);
  }

  private static String label(JsonNode field, String code) {
    for (JsonNode v : field.get("values")) {
      if (v.get("value").asText().equals(code)) {
        return v.get("label").asText();
      }
    }
    return null;
  }

  @Test
  void eachScheduleSaysWhatTheCallerMayDoWithIt() throws Exception {
    JsonNode mine = createCompanySchedule(null);
    assertEquals("{\"can\":{\"update\":true,\"delete\":true,\"run\":true,\"history\":false},\"locked\":[]}",
        mine.get("_meta").toString());
    long id = mine.get("id").asLong();
    assertEquals("{\"update\":false,\"delete\":false,\"run\":false,\"history\":false}",
        ok(200, call("GET", "/scheduler/schedules/" + id, null, reader)).get("_meta").get("can").toString());
    assertTrue(ok(200, call("GET", "/scheduler/schedules/" + id, null, admin)).get("_meta").get("can")
        .get("history").asBoolean());

    // a job with a permission of its own (test.report: masterdata.product.update) the manager doesn't hold
    JsonNode report = ok(201, call("POST", "/scheduler/schedules", "{\"name\": \"Report " + (++counter)
        + "\", \"jobKey\": \"test.report\", \"scheduleType\": \"INTERVAL\", \"interval\": \"PT1H\"}", admin));
    JsonNode asManager = ok(200, call("GET", "/scheduler/schedules/" + report.get("id").asLong(), null, manager));
    assertEquals("{\"update\":false,\"delete\":false,\"run\":false,\"history\":false}",
        asManager.get("_meta").get("can").toString());
    rejected(403, "PERMISSION_DENIED", call("POST", "/scheduler/schedules/" + report.get("id").asLong() + "/runs",
        null, manager)); // what _meta says is what the route does

    // install-wide: only with scheduler.system.manage
    JsonNode system = ok(200, call("GET", "/scheduler/schedules/" + systemScheduleId("users.purge-expired-sessions"),
        null, admin));
    assertTrue(system.get("_meta").get("can").get("run").asBoolean());
    // the list carries it too
    for (JsonNode row : ok(200, call("GET", "/scheduler/schedules", null, manager)).get("data")) {
      assertTrue(row.has("_meta"), row.toString());
      assertFalse(row.get("lastFailed").asBoolean());
    }
  }

  private static String value(JsonNode screen, String list, String code) {
    for (JsonNode v : screen.get("values").get(list)) {
      if (v.get("value").asText().equals(code)) {
        return v.get("label").asText();
      }
    }
    return null;
  }

  // ---- create ----

  @Test
  void createFillsDefaultsAndReturnsTheSchedule() throws Exception {
    var r = call("POST", "/scheduler/schedules", """
        {"name": "Nightly report", "jobKey": "test.any", "scheduleType": "CRON", "cronExpression": "0 7 * * MON-FRI",
         "parameters": {"days": 7}, "maxRetries": 2}""", manager);
    JsonNode s = ok(201, r);
    assertEquals("/scheduler/schedules/" + s.get("id").asLong(), r.headers().firstValue("Location").orElseThrow());
    assertEquals("COMPANY", s.get("scope").asText());
    assertEquals(0, s.get("version").asInt());
    assertTrue(s.get("jobRegistered").asBoolean());
    assertEquals("America/Toronto", s.get("timeZone").asText());
    assertTrue(s.get("isEnabled").asBoolean());
    assertEquals("FIRE_ONCE", s.get("misfirePolicy").asText());
    assertEquals(300, s.get("misfireThresholdSeconds").asInt());
    assertEquals(2, s.get("maxRetries").asInt());
    assertEquals(7, s.get("parameters").get("days").asInt());
    assertEquals(2, s.get("createdBy").asLong());
    assertTrue(s.get("runningOn").isNull());
  }

  @Test
  void createReportsEveryProblemAtOnce() throws Exception {
    var r = call("POST", "/scheduler/schedules", """
        {"jobKey": "test.any", "scheduleType": "CRON", "cronExpression": "0 25 * * *", "interval": "PT1H",
         "timeZone": "Mars/Olympus", "maxRetries": 99, "startAt": "tomorrow", "id": 5, "colour": "red"}""", manager);
    assertEquals(List.of("maxRetries:OUT_OF_RANGE", "startAt:INVALID_FORMAT", "id:READ_ONLY", "colour:UNKNOWN_FIELD",
        "name:REQUIRED", "interval:NOT_ALLOWED", "cronExpression:INVALID_CRON", "timeZone:INVALID_TIME_ZONE"),
        errors(r));
  }

  @Test
  void createChecksTheJobType() throws Exception {
    assertEquals(List.of("jobKey:UNKNOWN_JOB"), errors(call("POST", "/scheduler/schedules",
        "{\"name\": \"x\", \"jobKey\": \"no.such-job\", \"scheduleType\": \"CRON\", \"cronExpression\": \"@daily\"}",
        manager)));
    // a SYSTEM-only job cannot be scheduled for a company
    assertEquals(List.of("scope:NOT_ALLOWED_FOR_JOB"), errors(call("POST", "/scheduler/schedules",
        "{\"name\": \"x\", \"jobKey\": \"users.purge-expired-sessions\", \"scheduleType\": \"CRON\","
            + " \"cronExpression\": \"@daily\"}", manager)));
    // the job type's own parameter rules
    assertEquals(List.of("parameters.days:INVALID_TYPE"), errors(call("POST", "/scheduler/schedules",
        "{\"name\": \"x\", \"jobKey\": \"test.any\", \"scheduleType\": \"CRON\", \"cronExpression\": \"@daily\","
            + " \"parameters\": {\"days\": \"seven\"}}", manager)));
  }

  @Test
  void aJobsOwnPermissionIsRequiredToScheduleIt() throws Exception {
    String body = "{\"name\": \"Report " + (++counter) + "\", \"jobKey\": \"test.report\", \"scheduleType\": \"CRON\","
        + " \"cronExpression\": \"@daily\"}";
    rejected(403, "PERMISSION_DENIED", call("POST", "/scheduler/schedules", body, manager)); // lacks product.update
    ok(201, call("POST", "/scheduler/schedules", body, admin));
  }

  @Test
  void namesAreUniquePerCompany() throws Exception {
    JsonNode s = createCompanySchedule(null);
    String body = "{\"name\": \"" + s.get("name").asText() + "\", \"jobKey\": \"test.any\", \"scheduleType\": \"CRON\","
        + " \"cronExpression\": \"@daily\"}";
    assertEquals(List.of("name:ALREADY_EXISTS"), errors(call("POST", "/scheduler/schedules", body, manager)));
    ok(201, call("POST", "/scheduler/schedules", body, outsider)); // another company may use it
  }

  // ---- who sees what ----

  @Test
  void systemSchedulesNeedSchedulerSystem() throws Exception {
    long system = systemScheduleId("users.purge-expired-sessions");
    rejected(403, "PERMISSION_DENIED", call("POST", "/scheduler/schedules",
        "{\"name\": \"Mine\", \"jobKey\": \"test.any\", \"scope\": \"SYSTEM\", \"scheduleType\": \"INTERVAL\","
            + " \"interval\": \"PT1H\"}", manager));
    rejected(404, "NOT_FOUND", call("GET", "/scheduler/schedules/" + system, null, manager));
    rejected(403, "PERMISSION_DENIED", call("GET", "/scheduler/schedules?scope=SYSTEM", null, manager));

    List<String> managerSees = new ArrayList<>();
    ok(200, call("GET", "/scheduler/schedules", null, manager)).get("data")
        .forEach(s -> managerSees.add(s.get("scope").asText()));
    assertFalse(managerSees.contains("SYSTEM"));

    List<String> adminSees = new ArrayList<>();
    ok(200, call("GET", "/scheduler/schedules?limit=500", null, admin)).get("data")
        .forEach(s -> adminSees.add(s.get("scope").asText()));
    assertTrue(adminSees.contains("SYSTEM") && adminSees.contains("COMPANY"), adminSees.toString());
  }

  @Test
  void otherCompaniesSchedulesDoNotExist() throws Exception {
    long id = createCompanySchedule(null).get("id").asLong();
    rejected(404, "NOT_FOUND", call("GET", "/scheduler/schedules/" + id, null, outsider));
    rejected(404, "NOT_FOUND", call("POST", "/scheduler/schedules/" + id + "/runs", null, outsider));
    ok(200, call("GET", "/scheduler/schedules", null, outsider)).get("data")
        .forEach(s -> assertFalse(s.get("id").asLong() == id));
  }

  @Test
  void readersCanReadButNotChangeOrRun() throws Exception {
    JsonNode s = createCompanySchedule(null);
    long id = s.get("id").asLong();
    ok(200, call("GET", "/scheduler/schedules/" + id, null, reader));
    rejected(403, "PERMISSION_DENIED", call("PATCH", "/scheduler/schedules/" + id,
        "{\"version\": 0, \"isEnabled\": false}", reader));
    rejected(403, "PERMISSION_DENIED", call("POST", "/scheduler/schedules/" + id + "/runs", null, reader));
    rejected(403, "PERMISSION_DENIED", call("DELETE", "/scheduler/schedules/" + id + "?version=0", null, reader));
  }

  // ---- change and delete ----

  @Test
  void patchNeedsTheCurrentVersionAndKeepsWhatIsNotSent() throws Exception {
    long id = createCompanySchedule("\"description\": \"keep me\"").get("id").asLong();
    String path = "/scheduler/schedules/" + id;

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

    assertEquals(List.of("scope:READ_ONLY"), errors(call("PATCH", path, "{\"version\": 3, \"scope\": \"SYSTEM\"}",
        manager)));
    assertEquals(List.of("endAt:BEFORE_START"), errors(call("PATCH", path, "{\"version\": 3,"
        + " \"startAt\": \"2027-01-02T00:00:00Z\", \"endAt\": \"2027-01-01T00:00:00Z\"}", manager)));
  }

  @Test
  void deleteIsVersionedAndEndsQueuedRuns() throws Exception {
    long id = createCompanySchedule(null).get("id").asLong();
    String path = "/scheduler/schedules/" + id;
    long runId = ok(202, call("POST", path + "/runs", null, manager)).get("id").asLong();

    assertEquals(List.of("version:REQUIRED"), errors(call("DELETE", path, null, manager)));
    rejected(409, "VERSION_CONFLICT", call("DELETE", path + "?version=3", null, manager));
    ok(204, call("DELETE", path + "?version=0", null, manager));

    rejected(404, "NOT_FOUND", call("GET", path, null, manager));
    JsonNode run = ok(200, call("GET", "/scheduler/runs/" + runId, null, manager));
    assertEquals("SKIPPED", run.get("status").asText());
    assertEquals("Schedule deleted before the run started", run.get("errorMessage").asText());
  }

  // ---- audit ----

  @Test
  void changesAreAuditedAndShownInTheHistory() throws Exception {
    long id = createCompanySchedule("\"description\": \"keep me\"").get("id").asLong();
    String path = "/scheduler/schedules/" + id;
    // description is resent unchanged: only isEnabled and timeoutSeconds change
    ok(200, call("PATCH", path, "{\"version\": 0, \"description\": \"keep me\", \"isEnabled\": false,"
        + " \"timeoutSeconds\": 120}", manager));

    rejected(403, "PERMISSION_DENIED", call("GET", path + "/history", null, manager)); // no audit.history.read
    rejected(404, "NOT_FOUND", call("GET", path + "/history", null, outsider)); // another company's schedule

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
    assertEquals("DELETED", uow.executeReadOnly(u -> audit.history(u, "schedule", id, 1L, 1, 0)).getFirst().action());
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
    JsonNode p = ok(200, call("GET", "/scheduler/schedules/" + id + "/preview?count=3", null, reader));
    assertEquals("America/Toronto", p.get("timeZone").asText());
    assertEquals(3, p.get("times").size());
    p.get("times").forEach(t -> assertTrue(t.get("local").asText().matches(".*T07:00-0[45]:00"), t.toString()));
    rejected(400, "INVALID_PARAMETER", call("GET", "/scheduler/schedules/" + id + "/preview?count=500", null, reader));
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

  // ---- manual runs and history ----

  @Test
  void runNowQueuesARunActingAsTheCaller() throws Exception {
    long id = createCompanySchedule("\"isEnabled\": false").get("id").asLong(); // disabled: still runnable by hand
    var r = call("POST", "/scheduler/schedules/" + id + "/runs", "{\"parameters\": {\"days\": 3}}", manager);
    JsonNode run = ok(202, r);
    assertEquals("/scheduler/runs/" + run.get("id").asLong(), r.headers().firstValue("Location").orElseThrow());
    assertEquals("QUEUED", run.get("status").asText());
    assertFalse(run.get("isFinished").asBoolean()); // still going
    assertFalse(run.get("isFailure").asBoolean());
    assertEquals("MANUAL", run.get("trigger").asText());
    assertEquals(2, run.get("requestedBy").asLong());
    assertEquals(3, run.get("parametersOverride").get("days").asInt());

    rejected(409, "RUN_ALREADY_QUEUED", call("POST", "/scheduler/schedules/" + id + "/runs", null, manager));

    JsonNode history = ok(200, call("GET", "/scheduler/runs?scheduleId=" + id + "&status=queued", null, reader));
    assertEquals(1, history.get("data").size());
    assertEquals(50, history.get("page").get("limit").asInt());
  }

  @Test
  void runNowChecksTheBodyAndTheJob() throws Exception {
    long id = createCompanySchedule(null).get("id").asLong();
    String path = "/scheduler/schedules/" + id + "/runs";
    assertEquals(List.of("parameters.days:INVALID_TYPE"), errors(call("POST", path,
        "{\"parameters\": {\"days\": \"x\"}}", manager)));
    assertEquals(List.of("when:UNKNOWN_FIELD"), errors(call("POST", path, "{\"when\": \"now\"}", manager)));

    sql("UPDATE scheduled_jobs SET job_key = 'gone.job' WHERE id = " + id); // e.g. an older server's job
    assertEquals(List.of("scheduleId:UNKNOWN_JOB"), errors(call("POST", path, null, manager)));
    assertFalse(ok(200, call("GET", "/scheduler/schedules/" + id, null, manager)).get("jobRegistered").asBoolean());
  }

  @Test
  void systemRunsAndStackTracesAreForAdministrators() throws Exception {
    long system = systemScheduleId("users.purge-expired-sessions");
    long runId = ok(202, call("POST", "/scheduler/schedules/" + system + "/runs", null, admin)).get("id").asLong();
    // without scheduler.system.manage, system schedules and their runs are invisible
    rejected(404, "NOT_FOUND", call("POST", "/scheduler/schedules/" + system + "/runs", null, manager));
    rejected(404, "NOT_FOUND", call("GET", "/scheduler/runs/" + runId, null, manager));

    long companyId = createCompanySchedule(null).get("id").asLong();
    long failed = ok(202, call("POST", "/scheduler/schedules/" + companyId + "/runs", null, manager)).get("id").asLong();
    sql("UPDATE scheduled_job_runs SET status = 'FAILED', error_message = 'boom', error_detail = 'at Foo.bar()'"
        + " WHERE id = " + failed);
    JsonNode failedRun = ok(200, call("GET", "/scheduler/runs/" + failed, null, manager));
    assertTrue(failedRun.get("isFinished").asBoolean() && failedRun.get("isFailure").asBoolean());
    sql("UPDATE scheduled_jobs SET last_status = 'FAILED' WHERE id = " + companyId);
    assertTrue(ok(200, call("GET", "/scheduler/schedules/" + companyId, null, manager)).get("lastFailed")
        .asBoolean());
    assertTrue(failedRun.get("errorDetail").isNull());
    assertEquals("at Foo.bar()", ok(200, call("GET", "/scheduler/runs/" + failed, null, admin)).get("errorDetail")
        .asText());
  }

  @Test
  void badQueryParametersAre400() throws Exception {
    rejected(400, "INVALID_PARAMETER", call("GET", "/scheduler/runs?limit=0", null, reader));
    rejected(400, "INVALID_PARAMETER", call("GET", "/scheduler/runs?status=LOST", null, reader));
    rejected(400, "INVALID_PARAMETER", call("GET", "/scheduler/schedules?scope=GLOBAL", null, reader));
    rejected(404, "NOT_FOUND", call("GET", "/scheduler/schedules/abc", null, reader));
  }
}
