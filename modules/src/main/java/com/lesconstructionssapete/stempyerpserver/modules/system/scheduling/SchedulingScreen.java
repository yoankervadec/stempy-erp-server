package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.bool;
import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.integer;
import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.json;
import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.oneOf;
import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.string;
import static com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField.timestamp;

import java.util.Arrays;
import java.util.Collection;

import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobType;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.MisfirePolicy;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.RunStatus;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.TriggerType;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.schedule.ScheduleType;
import com.lesconstructionssapete.stempyerpserver.platform.web.Screen;

/**
 * The scheduler's screen for GET /meta (docs/ARCHITECTURE.md §17.5, §23.12):
 * schedules, their runs and the job types, served by SchedulingController
 * under /scheduler. The client builds the screen itself; this gives it the
 * fields it shows and edits, the words, what the caller may do, and the labels
 * of every code the API returns. What one schedule allows is in its own
 * {@code _meta} (SchedulingService).
 *
 * <ul>
 * <li>Seen by holders of scheduler.schedule.read (the company's schedules) or
 * scheduler.system.manage (install-wide ones), like the routes.
 * <li>{@code can}: manage, run, system (install-wide schedules and stack
 * traces), history (a schedule's audit history).
 * <li>{@code fields}: schedule (written with manage or system), runNow (the
 * body of "run now", with run or system), run and jobType (read-only), as
 * ScheduleForm, the run request and the views check and show them.
 * <li>{@code texts}: the fields' labels, then headings and buttons.
 * <li>{@code values}: scope, jobScope, scheduleType, misfirePolicy, status
 * (also a schedule's lastStatus), trigger, and job: one per registered job
 * type, so its name is translated
 * ("screen.schedule.value.job.{key}", in the bundle of the module that
 * registers the job; the platform's jobs in system.scheduling.yaml).
 * </ul>
 */
final class SchedulingScreen {

  static final String KEY = "schedule";

  private SchedulingScreen() {
  }

  /** @param jobTypes every registered job type (the scheduler is frozen before routes are registered) */
  static Screen of(Collection<JobType> jobTypes) {
    String maxSeconds = String.valueOf(ScheduleForm.MAX_SECONDS);
    return Screen.of(KEY, "/scheduler").permission(SchedulingService.READ, SchedulingService.SYSTEM)
        .capability("manage", SchedulingService.MANAGE)
        .capability("run", SchedulingService.RUN)
        .capability("system", SchedulingService.SYSTEM)
        .capability("history", AuditLog.READ_PERMISSION)
        .values("scope", names(ScheduleScope.values()))
        .values("jobScope", names(JobType.Scope.values()))
        .values("scheduleType", names(ScheduleType.values()))
        .values("misfirePolicy", names(MisfirePolicy.values()))
        .values("status", names(RunStatus.values()))
        .values("trigger", names(TriggerType.values()))
        .values("job", jobTypes.stream().map(JobType::key).sorted().toArray(String[]::new))
        // a schedule: ScheduleForm's rules, then what ScheduleView adds
        .fields("schedule",
            string("name").required().maxLength(100),
            string("description").maxLength(255),
            oneOf("jobKey", "job").required(),
            oneOf("scope", "scope").createOnly(), // COMPANY when left out
            oneOf("scheduleType", "scheduleType").required(),
            string("cronExpression").required().visibleWhen("scheduleType", ScheduleType.CRON.name()),
            string("interval").required().visibleWhen("scheduleType", ScheduleType.INTERVAL.name()),
            string("timeZone"),
            json("parameters"),
            bool("isEnabled"),
            timestamp("startAt"),
            timestamp("endAt"),
            oneOf("misfirePolicy", "misfirePolicy"),
            integer("misfireThresholdSeconds").min("0").max(maxSeconds),
            integer("timeoutSeconds").min("1").max(maxSeconds),
            integer("maxRetries").min("0").max("20"),
            integer("retryBackoffSeconds").min("1").max(String.valueOf(24 * 3600)),
            bool("jobRegistered").readOnly(),
            timestamp("nextRunAt").readOnly(),
            timestamp("lastRunAt").readOnly(),
            oneOf("lastStatus", "status").readOnly(),
            integer("retryAttempt").readOnly(),
            string("runningOn").readOnly(),
            timestamp("createdAt").readOnly(),
            integer("createdBy").readOnly(),
            timestamp("updatedAt").readOnly(),
            integer("updatedBy").readOnly())
        .writableWith("schedule", "manage", "system")
        // the body of POST /scheduler/schedules/{id}/runs
        .fields("runNow", json("parameters"))
        .writableWith("runNow", "run", "system")
        // a run (RunView)
        .fields("run",
            integer("scheduleId").readOnly(),
            oneOf("scope", "scope").readOnly(),
            oneOf("jobKey", "job").readOnly(),
            oneOf("trigger", "trigger").readOnly(),
            integer("requestedBy").readOnly(),
            json("parametersOverride").readOnly(),
            oneOf("status", "status").readOnly(),
            integer("attempt").readOnly(),
            timestamp("scheduledFor").readOnly(),
            timestamp("createdAt").readOnly(),
            timestamp("startedAt").readOnly(),
            timestamp("finishedAt").readOnly(),
            integer("durationMs").readOnly(),
            string("instanceId").readOnly(),
            string("resultSummary").readOnly(),
            string("errorMessage").readOnly(),
            string("errorDetail").readOnly())
        // a job type (JobTypeView)
        .fields("jobType",
            oneOf("key", "job").readOnly(),
            string("description").readOnly(),
            oneOf("scope", "jobScope").readOnly(),
            string("permission").readOnly(),
            integer("timeoutSeconds").readOnly(),
            json("defaultSchedule").readOnly())
        // headings and buttons
        .texts("schedules", "runs", "jobTypes", "preview", "nextRuns", "runNow", "runNowConfirm",
            "jobNotRegistered");
  }

  private static String[] names(Enum<?>[] constants) {
    return Arrays.stream(constants).map(Enum::name).toArray(String[]::new);
  }
}
