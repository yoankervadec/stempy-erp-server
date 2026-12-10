package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import java.time.Instant;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.RunStatus;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.TriggerType;

/**
 * A run of a schedule (scheduled_job_runs with the request's company_id;
 * install-wide runs in the SYSTEM company), read only: listed on its
 * schedule's page and on its own with the generic QUERY; GET one to follow a
 * run started with runNow. Its fields are written by the scheduler, and by a
 * schedule's runNow (a QUEUED manual run). ERROR_DETAIL (a stack trace) is
 * for scheduler.schedule.manage only.
 */
public final class ScheduleRun {

  private Long id;
  private Long companyId;
  private Long scheduleId;
  private String jobKey;
  private TriggerType trigger;
  private Long requestedBy;
  private JsonNode parametersOverride;
  private RunStatus status;
  private Long attempt;
  private Instant scheduledFor;
  private Instant createdAt;
  private Instant startedAt;
  private Instant finishedAt;
  private Long durationMs;
  private String instanceId;
  private String resultSummary;
  private String errorMessage;
  private String errorDetail;

  public static final EntityDefinition<ScheduleRun> DEF = EntityDefinition.of("scheduleRun", "scheduled_job_runs",
      ScheduleRun::new);

  public static final Field<ScheduleRun, Long> ID = DEF.id("id", r -> r.id, (r, v) -> r.id = v);

  public static final Field<ScheduleRun, Long> SCHEDULE_ID = DEF.integer("scheduleId", "schedule_id",
      r -> r.scheduleId, (r, v) -> r.scheduleId = v).readOnly().references(() -> Schedule.DEF);

  /** Copied from the schedule when the run was made, so history survives edits. */
  public static final Field<ScheduleRun, String> JOB_KEY = DEF.string("jobKey", "job_key", r -> r.jobKey,
      (r, v) -> r.jobKey = v).readOnly();

  public static final Field<ScheduleRun, TriggerType> TRIGGER = DEF.enumeration("trigger", "trigger_type",
      TriggerType.class, r -> r.trigger, (r, v) -> r.trigger = v).readOnly();

  /** The user a MANUAL run acts as; null otherwise. */
  public static final Field<ScheduleRun, Long> REQUESTED_BY = DEF.integer("requestedBy", "requested_by",
      r -> r.requestedBy, (r, v) -> r.requestedBy = v).readOnly().references(() -> User.DEF);

  /** MANUAL only: the parameters used instead of the schedule's. */
  public static final Field<ScheduleRun, JsonNode> PARAMETERS_OVERRIDE = DEF.json("parametersOverride",
      "parameters_override", r -> r.parametersOverride, (r, v) -> r.parametersOverride = v).readOnly();

  public static final Field<ScheduleRun, RunStatus> STATUS = DEF.enumeration("status", "status", RunStatus.class,
      r -> r.status, (r, v) -> r.status = v).readOnly();

  public static final Field<ScheduleRun, Long> ATTEMPT = DEF.integer("attempt", "attempt", r -> r.attempt,
      (r, v) -> r.attempt = v).readOnly();

  /** The fire time (SCHEDULE, RETRY) or the request time (MANUAL). */
  public static final Field<ScheduleRun, Instant> SCHEDULED_FOR = DEF.instant("scheduledFor", "scheduled_for",
      r -> r.scheduledFor, (r, v) -> r.scheduledFor = v).readOnly();

  public static final Field<ScheduleRun, Instant> CREATED_AT = DEF.instant("createdAt", "created_at",
      r -> r.createdAt, (r, v) -> r.createdAt = v).readOnly();

  public static final Field<ScheduleRun, Instant> STARTED_AT = DEF.instant("startedAt", "started_at",
      r -> r.startedAt, (r, v) -> r.startedAt = v).readOnly();

  public static final Field<ScheduleRun, Instant> FINISHED_AT = DEF.instant("finishedAt", "finished_at",
      r -> r.finishedAt, (r, v) -> r.finishedAt = v).readOnly();

  public static final Field<ScheduleRun, Long> DURATION_MS = DEF.integer("durationMs", "duration_ms",
      r -> r.durationMs, (r, v) -> r.durationMs = v).readOnly();

  public static final Field<ScheduleRun, String> INSTANCE_ID = DEF.string("instanceId", "instance_id",
      r -> r.instanceId, (r, v) -> r.instanceId = v).readOnly();

  public static final Field<ScheduleRun, String> RESULT_SUMMARY = DEF.string("resultSummary", "result_summary",
      r -> r.resultSummary, (r, v) -> r.resultSummary = v).readOnly();

  public static final Field<ScheduleRun, String> ERROR_MESSAGE = DEF.string("errorMessage", "error_message",
      r -> r.errorMessage, (r, v) -> r.errorMessage = v).readOnly();

  public static final Field<ScheduleRun, String> ERROR_DETAIL = DEF.string("errorDetail", "error_detail",
      r -> r.errorDetail, (r, v) -> r.errorDetail = v)
      .readOnly().readPermission(SchedulingService.MANAGE).notFilterable().notSortable();

  public static final Field<ScheduleRun, Long> COMPANY_ID = DEF.companyId(r -> r.companyId,
      (r, v) -> r.companyId = v);

  public static final Relation<ScheduleRun, Schedule> SCHEDULE_REL = DEF.manyToOne("schedule", () -> Schedule.DEF,
      "schedule_id");

  static {
    DEF.titleField(SCHEDULED_FOR)
        .listColumns(SCHEDULE_ID, JOB_KEY, TRIGGER, STATUS, SCHEDULED_FOR, STARTED_AT, FINISHED_AT, DURATION_MS,
            RESULT_SUMMARY, ERROR_MESSAGE)
        .defaultSort(SortKey.desc(ID));
  }
}
