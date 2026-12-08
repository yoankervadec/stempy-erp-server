package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import java.time.Instant;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.RunStatus;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.TriggerType;

/**
 * The fields of a run (scheduled_job_runs), all read only: written by the
 * scheduler, and by a schedule's runNow (a QUEUED manual run). Declared on
 * ScheduleRun.FIELDS and SystemScheduleRun.FIELDS. errorDetail (a stack
 * trace) is for scheduler.system.manage only.
 */
public final class RunColumns<E extends RunRecord> {

  public final Field<E, Long> id;
  public final Field<E, Long> scheduleId;
  /** Copied from the schedule when the run was made, so history survives edits. */
  public final Field<E, String> jobKey;
  public final Field<E, TriggerType> trigger;
  /** The user a MANUAL run acts as; null otherwise. */
  public final Field<E, Long> requestedBy;
  /** MANUAL only: the parameters used instead of the schedule's. */
  public final Field<E, JsonNode> parametersOverride;
  public final Field<E, RunStatus> status;
  public final Field<E, Long> attempt;
  /** The fire time (SCHEDULE, RETRY) or the request time (MANUAL). */
  public final Field<E, Instant> scheduledFor;
  public final Field<E, Instant> createdAt;
  public final Field<E, Instant> startedAt;
  public final Field<E, Instant> finishedAt;
  public final Field<E, Long> durationMs;
  public final Field<E, String> instanceId;
  public final Field<E, String> resultSummary;
  public final Field<E, String> errorMessage;
  public final Field<E, String> errorDetail;

  RunColumns(EntityDefinition<E> def, Supplier<? extends EntityDefinition<?>> schedule) {
    id = def.id("id", r -> r.id, (r, v) -> r.id = v);
    scheduleId = def.integer("scheduleId", "schedule_id", r -> r.scheduleId, (r, v) -> r.scheduleId = v).readOnly()
        .references(schedule);
    jobKey = def.string("jobKey", "job_key", r -> r.jobKey, (r, v) -> r.jobKey = v).readOnly();
    trigger = def.enumeration("trigger", "trigger_type", TriggerType.class, r -> r.trigger, (r, v) -> r.trigger = v)
        .readOnly();
    requestedBy = def.integer("requestedBy", "requested_by", r -> r.requestedBy, (r, v) -> r.requestedBy = v)
        .readOnly().references(() -> User.DEF);
    parametersOverride = def.json("parametersOverride", "parameters_override", r -> r.parametersOverride,
        (r, v) -> r.parametersOverride = v).readOnly();
    status = def.enumeration("status", "status", RunStatus.class, r -> r.status, (r, v) -> r.status = v).readOnly();
    attempt = def.integer("attempt", "attempt", r -> r.attempt, (r, v) -> r.attempt = v).readOnly();
    scheduledFor = def.instant("scheduledFor", "scheduled_for", r -> r.scheduledFor, (r, v) -> r.scheduledFor = v)
        .readOnly();
    createdAt = def.instant("createdAt", "created_at", r -> r.createdAt, (r, v) -> r.createdAt = v).readOnly();
    startedAt = def.instant("startedAt", "started_at", r -> r.startedAt, (r, v) -> r.startedAt = v).readOnly();
    finishedAt = def.instant("finishedAt", "finished_at", r -> r.finishedAt, (r, v) -> r.finishedAt = v).readOnly();
    durationMs = def.integer("durationMs", "duration_ms", r -> r.durationMs, (r, v) -> r.durationMs = v).readOnly();
    instanceId = def.string("instanceId", "instance_id", r -> r.instanceId, (r, v) -> r.instanceId = v).readOnly();
    resultSummary = def.string("resultSummary", "result_summary", r -> r.resultSummary,
        (r, v) -> r.resultSummary = v).readOnly();
    errorMessage = def.string("errorMessage", "error_message", r -> r.errorMessage, (r, v) -> r.errorMessage = v)
        .readOnly();
    errorDetail = def.string("errorDetail", "error_detail", r -> r.errorDetail, (r, v) -> r.errorDetail = v)
        .readOnly().readPermission(SchedulingService.SYSTEM).notFilterable().notSortable();

    def.titleField(scheduledFor)
        .listColumns(scheduleId, jobKey, trigger, status, scheduledFor, startedAt, finishedAt, durationMs,
            resultSummary, errorMessage)
        .defaultSort(SortKey.desc(id));
  }
}
