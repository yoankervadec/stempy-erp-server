package com.lesconstructionssapete.stempyerpserver.modules.scheduler;

import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.RunStatus;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.SchedulerSettings;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.TriggerType;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.internal.RunRepository;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.internal.RunRepository.NewRun;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.internal.RunRepository.RunRow;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.internal.ScheduleRepository;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * The jobs that ship with the server: their default schedules, and what they
 * do when run (started by hand here, as an administrator would).
 */
class BuiltInJobsMySqlTest {

  private static final SchedulerSettings SETTINGS = new SchedulerSettings(true, Duration.ofMillis(100), 2,
      Duration.ofSeconds(3), Duration.ofMinutes(1), Duration.ofSeconds(1), Duration.ofDays(90), "instance-a");

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private final ScheduleRepository schedules = new ScheduleRepository();
  private final RunRepository runs = new RunRepository();

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(BuiltInJobsMySqlTest.class, AuthSettings.defaults(), BuiltInJobsMySqlTest::seed);
    uow = new UnitOfWorkFactory(stack.dataSource());
    stack.host().startScheduler(SETTINGS);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  private static final long U1 = 2;

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME", "description", "Acme Inc.");
    seed.user(U1, "U1", "Admin", ACME);
    seed.member(U1, ACME);
  }

  // ---- helpers ----

  private long scheduleOf(String jobKey) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, "SELECT id FROM scheduled_jobs WHERE job_key = ?",
        rs -> rs.getLong(1), jobKey)).orElseThrow(() -> new AssertionError("no schedule for " + jobKey));
  }

  /** Queues a manual run as U1 and waits for it to end. */
  private RunRow runByHand(String jobKey, String parameters) {
    long scheduleId = scheduleOf(jobKey);
    long runId = uow.execute(u -> {
      Instant now = schedules.now(u);
      return runs.insert(u, new NewRun(scheduleId, jobKey, SystemActor.COMPANY_ID, TriggerType.MANUAL, U1, parameters,
          RunStatus.QUEUED, 1, now, now, null, null));
    });
    long deadline = System.nanoTime() + Duration.ofSeconds(15).toNanos();
    while (System.nanoTime() < deadline) {
      RunRow run = uow.executeReadOnly(u -> runs.findById(u, runId)).orElseThrow();
      if (run.status().isFinished()) {
        return run;
      }
      try {
        Thread.sleep(50);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        break;
      }
    }
    return fail("run " + runId + " of " + jobKey + " did not finish");
  }

  private int count(String sql) {
    return uow.executeReadOnly(u -> Jdbc.queryFirst(u, sql, rs -> rs.getInt(1))).orElseThrow();
  }

  // ---- default schedules ----

  @Test
  void everyBuiltInJobComesWithAScheduleOwnedBySystem() {
    long system = SystemActor.USER_ID;
    var rows = uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT job_key, COALESCE(cron_expression, interval_value), time_zone, company_id, created_by
        FROM scheduled_jobs ORDER BY job_key""",
        rs -> List.of(rs.getString(1), rs.getString(2), rs.getString(3), String.valueOf(rs.getObject(4)),
            rs.getLong(5))));
    assertEquals(List.of(
        List.of("audit.prune", "0 4 * * *", "America/Toronto", "1", system),
        List.of("idempotency.prune", "15 4 * * *", "America/Toronto", "1", system),
        List.of("inventory.reservations.allocate", "PT1M", "UTC", "1", system),
        List.of("outbox.prune", "45 3 * * *", "America/Toronto", "1", system),
        List.of("pricing.apply-price-changes", "*/15 * * * *", "America/Toronto", "1", system),
        List.of("scheduler.prune-runs", "30 3 * * *", "America/Toronto", "1", system),
        List.of("users.purge-expired-sessions", "15 * * * *", "America/Toronto", "1", system)), rows);
  }

  // ---- scheduler.prune-runs ----

  @Test
  void pruneDeletesOnlyFinishedRunsOlderThanTheRetention() {
    long target = uow.execute(u -> Jdbc.insert(u,
        """
            INSERT INTO scheduled_jobs (company_id, job_key, name, schedule_type, cron_expression, time_zone, is_enabled, version, misfire_policy, misfire_threshold_seconds, max_retries, retry_backoff_seconds, retry_attempt, created_at, created_by, updated_at, updated_by, live_key)
            VALUES (1, 'some.job', 'History', 'CRON', '0 0 * * *', 'UTC', FALSE, 0, 'FIRE_ONCE', 300, 0, 60, 0, UTC_TIMESTAMP(), ?, UTC_TIMESTAMP(), ?, 1)""",
        SystemActor.USER_ID, SystemActor.USER_ID));
    uow.run(u -> {
      Instant now = schedules.now(u);
      for (int days : new int[] { 200, 100, 31, 5 }) {
        Instant at = now.minus(Duration.ofDays(days));
        long id = runs.insert(u,
            new NewRun(target, "some.job", SystemActor.COMPANY_ID, TriggerType.SCHEDULE, null, null,
                RunStatus.RUNNING, 1, at, at, at, "x"));
        runs.finish(u, id, RunStatus.SUCCEEDED, at, 1L, null, null, null);
      }
      Instant old = now.minus(Duration.ofDays(300)); // still RUNNING: never pruned
      runs.insert(u,
          new NewRun(target, "some.job", SystemActor.COMPANY_ID, TriggerType.SCHEDULE, null, null, RunStatus.RUNNING, 1,
              old, old, old, "x"));
    });
    String remaining = "SELECT COUNT(*) FROM scheduled_job_runs WHERE schedule_id = " + target;

    RunRow defaultRetention = runByHand("scheduler.prune-runs", null); // P90D from the settings
    assertEquals(RunStatus.SUCCEEDED, defaultRetention.status(), defaultRetention.errorMessage());
    assertTrue(defaultRetention.resultSummary().startsWith("2 run(s) finished before"),
        defaultRetention.resultSummary());
    assertEquals(3, count(remaining));

    RunRow override = runByHand("scheduler.prune-runs", "{\"retention\": \"P30D\"}");
    assertTrue(override.resultSummary().startsWith("1 run(s)"), override.resultSummary());
    assertTrue(override.resultSummary().endsWith("(retention PT720H)"), override.resultSummary());
    assertEquals(2, count(remaining));
  }

  @Test
  void pruneRejectsABadRetention() {
    RunRow run = runByHand("scheduler.prune-runs", "{\"retention\": \"PT1H\"}");
    assertEquals(RunStatus.FAILED, run.status());
    assertTrue(run.errorMessage().contains("parameters.retention"), run.errorMessage());
  }

  // ---- audit.prune ----

  @Test
  void auditPruneKeepsTheRetentionAndNeverLessThanSixYears() {
    uow.run(u -> {
      // months ago: 100 (8 years and 4 months), 80 (6 years and 8 months), 1
      for (int months : new int[] { 100, 80, 1 }) {
        Jdbc.update(u, """
            INSERT INTO audit_log (company_id, entity, entity_id, action, created_at, created_by)
            VALUES (1, 'product', ?, 'UPDATED', UTC_TIMESTAMP() - INTERVAL ? MONTH, ?)""", months, months, U1);
      }
    });
    String remaining = "SELECT COUNT(*) FROM audit_log WHERE entity = 'product' AND entity_id IN (100, 80, 1)";

    RunRow byDefault = runByHand("audit.prune", null); // P7Y
    assertEquals(RunStatus.SUCCEEDED, byDefault.status(), byDefault.errorMessage());
    assertTrue(byDefault.resultSummary().startsWith("1 audit entry from before"), byDefault.resultSummary());
    assertTrue(byDefault.resultSummary().endsWith("(retention P7Y)"), byDefault.resultSummary());
    assertEquals(2, count(remaining));

    RunRow sixYears = runByHand("audit.prune", "{\"retention\": \"P6Y\"}");
    assertTrue(sixYears.resultSummary().startsWith("1 audit entry"), sixYears.resultSummary());
    assertEquals(1, count(remaining));

    RunRow tooShort = runByHand("audit.prune", "{\"retention\": \"P1Y\"}");
    assertEquals(RunStatus.FAILED, tooShort.status());
    assertTrue(tooShort.errorMessage().contains("parameters.retention"), tooShort.errorMessage());
    assertEquals(1, count(remaining));
  }

  // ---- outbox.prune ----

  @Test
  void outboxPruneDeletesOnlyOldDeliveredAndDeadMessages() {
    uow.run(u -> {
      // status, processed days ago (null: not processed)
      Object[][] rows = { { "SUCCEEDED", 30 }, { "SUCCEEDED", 8 }, { "SUCCEEDED", 1 }, { "DEAD", 100 },
          { "DEAD", 10 }, { "PENDING", null }, { "PROCESSING", null } };
      for (Object[] r : rows) {
        Jdbc.update(u, """
            INSERT INTO outbox (subscription_key, event_type, payload, company_id, status, available_at, created_at,
              created_by, processed_at, attempt)
            VALUES ('some.key', 'x.Y', '{}', ?, ?, UTC_TIMESTAMP() - INTERVAL 200 DAY,
              UTC_TIMESTAMP() - INTERVAL 200 DAY, ?, UTC_TIMESTAMP() - INTERVAL ? DAY, 0)""", ACME, r[0], U1, r[1]);
      }
    });

    RunRow run = runByHand("outbox.prune", null); // P7D and P90D: the outbox was not started, so the defaults
    assertEquals(RunStatus.SUCCEEDED, run.status(), run.errorMessage());
    assertEquals("2 delivered (retention PT168H) and 1 dead (retention PT2160H) message(s) deleted",
        run.resultSummary());
    assertEquals(List.of("DEAD", "PENDING", "PROCESSING", "SUCCEEDED"), uow.executeReadOnly(u -> Jdbc.queryList(u,
        "SELECT status FROM outbox ORDER BY CAST(status AS CHAR)", rs -> rs.getString(1))));
  }

  // ---- users.purge-expired-sessions ----

  @Test
  void sessionPurgeKeepsOnlyLiveSessions() {
    uow.run(u -> Jdbc.update(u, """
        INSERT INTO user_sessions (company_id, user_id, token_hash, created_at, created_by, last_seen_at, expires_at,
          revoked_at)
        VALUES
          (1, ?, UNHEX(SHA2('live', 256)),    UTC_TIMESTAMP() - INTERVAL 1 HOUR, ?, UTC_TIMESTAMP(),
              UTC_TIMESTAMP() + INTERVAL 1 DAY, NULL),
          (1, ?, UNHEX(SHA2('revoked', 256)), UTC_TIMESTAMP() - INTERVAL 1 HOUR, ?, UTC_TIMESTAMP(),
              UTC_TIMESTAMP() + INTERVAL 1 DAY, UTC_TIMESTAMP()),
          (1, ?, UNHEX(SHA2('expired', 256)), UTC_TIMESTAMP() - INTERVAL 8 DAY, ?, UTC_TIMESTAMP() - INTERVAL 1 HOUR,
              UTC_TIMESTAMP() - INTERVAL 1 MINUTE, NULL),
          (1, ?, UNHEX(SHA2('idle', 256)),    UTC_TIMESTAMP() - INTERVAL 1 DAY, ?, UTC_TIMESTAMP() - INTERVAL 9 HOUR,
              UTC_TIMESTAMP() + INTERVAL 5 DAY, NULL)""", U1, U1, U1, U1, U1, U1, U1, U1));
    // POS sessions (§37.6): one live, one idle past the POS timeout, one under the idle account session
    uow.run(u -> Jdbc.update(u, """
        INSERT INTO user_sessions (company_id, user_id, token_hash, created_at, created_by, last_seen_at, expires_at,
          parent_session_id, pos_company_id)
        SELECT 1, p.user_id, UNHEX(SHA2(c.token, 256)), UTC_TIMESTAMP(), p.user_id,
          UTC_TIMESTAMP() - INTERVAL c.idle_minutes MINUTE, p.expires_at, p.id, 1
        FROM user_sessions p
        JOIN (SELECT 'live' AS parent, 'pos-live' AS token, 0 AS idle_minutes
          UNION ALL SELECT 'live', 'pos-idle', 31
          UNION ALL SELECT 'idle', 'pos-orphan', 0) c ON p.token_hash = UNHEX(SHA2(c.parent, 256))"""));

    RunRow run = runByHand("users.purge-expired-sessions", null);
    assertEquals(RunStatus.SUCCEEDED, run.status(), run.errorMessage());
    assertEquals("5 session(s) deleted", run.resultSummary());
    assertEquals(1, count("SELECT COUNT(*) FROM user_sessions WHERE token_hash = UNHEX(SHA2('live', 256))"));
    assertEquals(1, count("SELECT COUNT(*) FROM user_sessions WHERE token_hash = UNHEX(SHA2('pos-live', 256))"));
    assertEquals(2, count("SELECT COUNT(*) FROM user_sessions"));
  }
}
