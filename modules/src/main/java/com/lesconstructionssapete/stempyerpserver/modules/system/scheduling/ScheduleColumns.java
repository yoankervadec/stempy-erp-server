package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import java.time.Instant;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.MisfirePolicy;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.RunStatus;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.schedule.ScheduleType;

/**
 * The fields of a schedule (scheduled_jobs), declared on Schedule.FIELDS.
 * What a user may set
 * is what ScheduleForm accepts; the limits here are the same, so /meta tells
 * the client what the form checks. The runtime state (next run, last result,
 * the lease) is written by the scheduler only.
 *
 * jobKey's values are every job type, set by SchedulingModule with oneOf
 * before the routes; which ones a company may schedule is SchedulingService's
 * rule (NOT_ALLOWED_FOR_JOB), and GET /scheduler/job-types lists only those. scheduleType isn't required: left out on
 * create, the job type's default schedule gives the timing (SchedulingService).
 */
public final class ScheduleColumns<E extends ScheduleRecord> {

  public final Field<E, String> name;
  public final Field<E, String> description;
  public final Field<E, String> jobKey;
  public final Field<E, ScheduleType> scheduleType;
  public final Field<E, String> cronExpression;
  /** ISO-8601 duration (PT15M), counted from startAt, else from the creation. */
  public final Field<E, String> interval;
  public final Field<E, String> timeZone;
  /** The job's parameters, a JSON object its job type checks (ParameterValidator). */
  public final Field<E, JsonNode> parameters;
  public final Field<E, Boolean> isEnabled;
  public final Field<E, Instant> startAt;
  public final Field<E, Instant> endAt;
  public final Field<E, MisfirePolicy> misfirePolicy;
  public final Field<E, Long> misfireThresholdSeconds;
  /** Null: the job type's own timeout. */
  public final Field<E, Long> timeoutSeconds;
  public final Field<E, Long> maxRetries;
  public final Field<E, Long> retryBackoffSeconds;
  /** Null: disabled, finished (past endAt) or not yet computed by the scheduler. */
  public final Field<E, Instant> nextRunAt;
  public final Field<E, Instant> lastRunAt;
  public final Field<E, RunStatus> lastStatus;
  /** Consecutive failures of the current fire. */
  public final Field<E, Long> retryAttempt;
  /** The server instance running it; with runningUntil, its lease (running while runningUntil is ahead). */
  public final Field<E, String> runningOn;
  public final Field<E, Instant> runningUntil;

  ScheduleColumns(EntityDefinition<E> def) {
    String maxSeconds = String.valueOf(ScheduleForm.MAX_SECONDS);
    name = def.string("name", "name", s -> s.name, (s, v) -> s.name = v).required().maxLength(100);
    description = def.string("description", "description", s -> s.description, (s, v) -> s.description = v)
        .maxLength(255);
    jobKey = def.string("jobKey", "job_key", s -> s.jobKey, (s, v) -> s.jobKey = v).required().immutable()
        .maxLength(100);
    scheduleType = def.enumeration("scheduleType", "schedule_type", ScheduleType.class, s -> s.scheduleType,
        (s, v) -> s.scheduleType = v);
    cronExpression = def.string("cronExpression", "cron_expression", s -> s.cronExpression,
        (s, v) -> s.cronExpression = v).maxLength(100);
    interval = def.string("interval", "interval_value", s -> s.interval, (s, v) -> s.interval = v).maxLength(30);
    timeZone = def.string("timeZone", "time_zone", s -> s.timeZone, (s, v) -> s.timeZone = v).maxLength(50);
    parameters = def.json("parameters", "parameters", s -> s.parameters, (s, v) -> s.parameters = v);
    isEnabled = def.enabled(s -> s.isEnabled, (s, v) -> s.isEnabled = v);
    startAt = def.instant("startAt", "start_at", s -> s.startAt, (s, v) -> s.startAt = v);
    endAt = def.instant("endAt", "end_at", s -> s.endAt, (s, v) -> s.endAt = v);
    misfirePolicy = def.enumeration("misfirePolicy", "misfire_policy", MisfirePolicy.class, s -> s.misfirePolicy,
        (s, v) -> s.misfirePolicy = v);
    misfireThresholdSeconds = def.integer("misfireThresholdSeconds", "misfire_threshold_seconds",
        s -> s.misfireThresholdSeconds, (s, v) -> s.misfireThresholdSeconds = v).min("0").max(maxSeconds);
    timeoutSeconds = def.integer("timeoutSeconds", "timeout_seconds", s -> s.timeoutSeconds,
        (s, v) -> s.timeoutSeconds = v).min("1").max(maxSeconds);
    maxRetries = def.integer("maxRetries", "max_retries", s -> s.maxRetries, (s, v) -> s.maxRetries = v)
        .min("0").max(String.valueOf(ScheduleForm.MAX_RETRIES));
    retryBackoffSeconds = def.integer("retryBackoffSeconds", "retry_backoff_seconds", s -> s.retryBackoffSeconds,
        (s, v) -> s.retryBackoffSeconds = v).min("1").max(String.valueOf(ScheduleForm.MAX_BACKOFF_SECONDS));
    nextRunAt = def.instant("nextRunAt", "next_run_at", s -> s.nextRunAt, (s, v) -> s.nextRunAt = v).readOnly();
    lastRunAt = def.instant("lastRunAt", "last_run_at", s -> s.lastRunAt, (s, v) -> s.lastRunAt = v).readOnly();
    lastStatus = def.enumeration("lastStatus", "last_status", RunStatus.class, s -> s.lastStatus,
        (s, v) -> s.lastStatus = v).readOnly();
    retryAttempt = def.integer("retryAttempt", "retry_attempt", s -> s.retryAttempt, (s, v) -> s.retryAttempt = v)
        .readOnly();
    runningOn = def.string("runningOn", "locked_by", s -> s.runningOn, (s, v) -> s.runningOn = v).readOnly();
    runningUntil = def.instant("runningUntil", "locked_until", s -> s.runningUntil, (s, v) -> s.runningUntil = v)
        .readOnly();

    // a new schedule's values, as ScheduleFields.defaults()
    ScheduleFields d = ScheduleFields.defaults();
    timeZone.defaultValue(d.timeZone());
    isEnabled.defaultValue(d.enabled());
    misfirePolicy.defaultValue(d.misfirePolicy());
    misfireThresholdSeconds.defaultValue((long) d.misfireThresholdSeconds());
    maxRetries.defaultValue((long) d.maxRetries());
    retryBackoffSeconds.defaultValue((long) d.retryBackoffSeconds());
    def.titleField(name).subtitleField(description)
        .listColumns(name, jobKey, scheduleType, isEnabled, nextRunAt, lastRunAt, lastStatus)
        .defaultSort(SortKey.asc(name));
  }
}
