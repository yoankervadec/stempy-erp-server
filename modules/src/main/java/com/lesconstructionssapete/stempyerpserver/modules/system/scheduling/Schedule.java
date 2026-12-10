package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import java.time.Instant;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.MisfirePolicy;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.RunStatus;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.schedule.ScheduleType;

/**
 * A schedule (scheduled_jobs with the request's company_id,
 * docs/ARCHITECTURE.md §17.5), for the generic reads: list, record, new
 * record and history. Written by SchedulingService (ScheduleForm's rules, the
 * job type's), which is also its RecordRules. In the SYSTEM company these are
 * the install-wide schedules (housekeeping, the job types' default ones).
 *
 * What a user may set is what ScheduleForm accepts; the limits here are the
 * same, so /meta tells the client what the form checks. The runtime state
 * (next run, last result, the lease) is written by the scheduler only.
 *
 * JOB_KEY's values are every job type, set by SchedulingModule with oneOf
 * before the routes; which ones a company may schedule is SchedulingService's
 * rule (NOT_ALLOWED_FOR_JOB), and GET /scheduler/job-types lists only those.
 * SCHEDULE_TYPE isn't required: left out on create, the job type's default
 * schedule gives the timing (SchedulingService).
 */
public final class Schedule extends StandardEntity {

  private String name;
  private String description;
  private String jobKey;
  private ScheduleType scheduleType;
  private String cronExpression;
  private String interval;
  private String timeZone;
  private JsonNode parameters;
  private Boolean isEnabled;
  private Instant startAt;
  private Instant endAt;
  private MisfirePolicy misfirePolicy;
  private Long misfireThresholdSeconds;
  private Long timeoutSeconds;
  private Long maxRetries;
  private Long retryBackoffSeconds;
  private Instant nextRunAt;
  private Instant lastRunAt;
  private RunStatus lastStatus;
  private Long retryAttempt;
  private String runningOn;
  private Instant runningUntil;

  private static final String MAX_SECONDS = String.valueOf(ScheduleForm.MAX_SECONDS);

  /** The entity name: generic routes and the audit log both use it. */
  public static final EntityDefinition<Schedule> DEF = Entities.define("schedule", "scheduled_jobs", Schedule::new);

  public static final Field<Schedule, String> NAME = DEF.string("name", "name", s -> s.name, (s, v) -> s.name = v)
      .required().maxLength(100);

  public static final Field<Schedule, String> DESCRIPTION = DEF.string("description", "description",
      s -> s.description, (s, v) -> s.description = v).maxLength(255);

  public static final Field<Schedule, String> JOB_KEY = DEF.string("jobKey", "job_key", s -> s.jobKey,
      (s, v) -> s.jobKey = v).required().immutable().maxLength(100);

  public static final Field<Schedule, ScheduleType> SCHEDULE_TYPE = DEF.enumeration("scheduleType", "schedule_type",
      ScheduleType.class, s -> s.scheduleType, (s, v) -> s.scheduleType = v);

  public static final Field<Schedule, String> CRON_EXPRESSION = DEF.string("cronExpression", "cron_expression",
      s -> s.cronExpression, (s, v) -> s.cronExpression = v).maxLength(100);

  /** ISO-8601 duration (PT15M), counted from startAt, else from the creation. */
  public static final Field<Schedule, String> INTERVAL = DEF.string("interval", "interval_value", s -> s.interval,
      (s, v) -> s.interval = v).maxLength(30);

  public static final Field<Schedule, String> TIME_ZONE = DEF.string("timeZone", "time_zone", s -> s.timeZone,
      (s, v) -> s.timeZone = v).maxLength(50);

  /** The job's parameters, a JSON object its job type checks (ParameterValidator). */
  public static final Field<Schedule, JsonNode> PARAMETERS = DEF.json("parameters", "parameters", s -> s.parameters,
      (s, v) -> s.parameters = v);

  public static final Field<Schedule, Boolean> IS_ENABLED = DEF.enabled(s -> s.isEnabled, (s, v) -> s.isEnabled = v);

  public static final Field<Schedule, Instant> START_AT = DEF.instant("startAt", "start_at", s -> s.startAt,
      (s, v) -> s.startAt = v);

  public static final Field<Schedule, Instant> END_AT = DEF.instant("endAt", "end_at", s -> s.endAt,
      (s, v) -> s.endAt = v);

  public static final Field<Schedule, MisfirePolicy> MISFIRE_POLICY = DEF.enumeration("misfirePolicy",
      "misfire_policy", MisfirePolicy.class, s -> s.misfirePolicy, (s, v) -> s.misfirePolicy = v);

  public static final Field<Schedule, Long> MISFIRE_THRESHOLD_SECONDS = DEF.integer("misfireThresholdSeconds",
      "misfire_threshold_seconds", s -> s.misfireThresholdSeconds, (s, v) -> s.misfireThresholdSeconds = v)
      .min("0").max(MAX_SECONDS);

  /** Null: the job type's own timeout. */
  public static final Field<Schedule, Long> TIMEOUT_SECONDS = DEF.integer("timeoutSeconds", "timeout_seconds",
      s -> s.timeoutSeconds, (s, v) -> s.timeoutSeconds = v).min("1").max(MAX_SECONDS);

  public static final Field<Schedule, Long> MAX_RETRIES = DEF.integer("maxRetries", "max_retries",
      s -> s.maxRetries, (s, v) -> s.maxRetries = v).min("0").max(String.valueOf(ScheduleForm.MAX_RETRIES));

  public static final Field<Schedule, Long> RETRY_BACKOFF_SECONDS = DEF.integer("retryBackoffSeconds",
      "retry_backoff_seconds", s -> s.retryBackoffSeconds, (s, v) -> s.retryBackoffSeconds = v)
      .min("1").max(String.valueOf(ScheduleForm.MAX_BACKOFF_SECONDS));

  /** Null: disabled, finished (past endAt) or not yet computed by the scheduler. */
  public static final Field<Schedule, Instant> NEXT_RUN_AT = DEF.instant("nextRunAt", "next_run_at",
      s -> s.nextRunAt, (s, v) -> s.nextRunAt = v).readOnly();

  public static final Field<Schedule, Instant> LAST_RUN_AT = DEF.instant("lastRunAt", "last_run_at",
      s -> s.lastRunAt, (s, v) -> s.lastRunAt = v).readOnly();

  public static final Field<Schedule, RunStatus> LAST_STATUS = DEF.enumeration("lastStatus", "last_status",
      RunStatus.class, s -> s.lastStatus, (s, v) -> s.lastStatus = v).readOnly();

  /** Consecutive failures of the current fire. */
  public static final Field<Schedule, Long> RETRY_ATTEMPT = DEF.integer("retryAttempt", "retry_attempt",
      s -> s.retryAttempt, (s, v) -> s.retryAttempt = v).readOnly();

  /** The server instance running it; with RUNNING_UNTIL, its lease (running while that is ahead). */
  public static final Field<Schedule, String> RUNNING_ON = DEF.string("runningOn", "locked_by", s -> s.runningOn,
      (s, v) -> s.runningOn = v).readOnly();

  public static final Field<Schedule, Instant> RUNNING_UNTIL = DEF.instant("runningUntil", "locked_until",
      s -> s.runningUntil, (s, v) -> s.runningUntil = v).readOnly();

  /** Its runs, newest first (its page's table). */
  public static final Relation<Schedule, ScheduleRun> RUNS_REL = DEF.oneToMany("runs", () -> ScheduleRun.DEF,
      "schedule_id");

  static {
    // a new schedule's values, as ScheduleFields.defaults()
    ScheduleFields d = ScheduleFields.defaults();
    TIME_ZONE.defaultValue(d.timeZone());
    IS_ENABLED.defaultValue(d.enabled());
    MISFIRE_POLICY.defaultValue(d.misfirePolicy());
    MISFIRE_THRESHOLD_SECONDS.defaultValue((long) d.misfireThresholdSeconds());
    MAX_RETRIES.defaultValue((long) d.maxRetries());
    RETRY_BACKOFF_SECONDS.defaultValue((long) d.retryBackoffSeconds());
    DEF.titleField(NAME).subtitleField(DESCRIPTION)
        .listColumns(NAME, JOB_KEY, SCHEDULE_TYPE, IS_ENABLED, NEXT_RUN_AT, LAST_RUN_AT, LAST_STATUS)
        .defaultSort(SortKey.asc(NAME));
  }
}
