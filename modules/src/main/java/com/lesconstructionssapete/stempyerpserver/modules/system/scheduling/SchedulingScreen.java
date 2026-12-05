package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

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
 * words, what the caller may do, and the labels of every code the API
 * returns.
 *
 * <ul>
 * <li>Seen by holders of scheduler.schedule.read (the company's schedules) or
 * scheduler.system.manage (install-wide ones), like the routes.
 * <li>{@code can}: manage, run, system (install-wide schedules and stack
 * traces), history (a schedule's audit history).
 * <li>{@code texts}: the API's field names, then headings and buttons.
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
    return Screen.of(KEY, "/scheduler").permission(SchedulingService.READ, SchedulingService.SYSTEM)
        .capability("manage", SchedulingService.MANAGE)
        .capability("run", SchedulingService.RUN)
        .capability("system", SchedulingService.SYSTEM)
        .capability("history", AuditLog.READ_PERMISSION)
        // a schedule (ScheduleView, ScheduleFields)
        .texts("name", "description", "jobKey", "jobRegistered", "scope", "scheduleType", "cronExpression",
            "interval", "timeZone", "parameters", "isEnabled", "startAt", "endAt", "misfirePolicy",
            "misfireThresholdSeconds", "timeoutSeconds", "maxRetries", "retryBackoffSeconds", "nextRunAt",
            "lastRunAt", "lastStatus", "retryAttempt", "runningOn", "createdAt", "createdBy", "updatedAt",
            "updatedBy")
        // a run (RunView)
        .texts("trigger", "requestedBy", "parametersOverride", "status", "attempt", "scheduledFor", "startedAt",
            "finishedAt", "durationMs", "instanceId", "resultSummary", "errorMessage", "errorDetail")
        // a job type (JobTypeView)
        .texts("permission", "defaultSchedule")
        // headings and buttons
        .texts("schedules", "runs", "jobTypes", "preview", "nextRuns", "runNow", "runNowConfirm",
            "jobNotRegistered")
        .values("scope", names(ScheduleScope.values()))
        .values("jobScope", names(JobType.Scope.values()))
        .values("scheduleType", names(ScheduleType.values()))
        .values("misfirePolicy", names(MisfirePolicy.values()))
        .values("status", names(RunStatus.values()))
        .values("trigger", names(TriggerType.values()))
        .values("job", jobTypes.stream().map(JobType::key).sorted().toArray(String[]::new));
  }

  private static String[] names(Enum<?>[] constants) {
    return Arrays.stream(constants).map(Enum::name).toArray(String[]::new);
  }
}
