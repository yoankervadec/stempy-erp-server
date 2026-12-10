package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.schedule.ScheduleType;

/**
 * HTTP for the scheduler admin API (docs/API_GUIDE.md, "Scheduler"). The
 * request company's schedules ({path} = /scheduler/schedules, resource
 * schedule); in the SYSTEM company, the install-wide ones
 * (SchedulingModule.servesSystemCompany):
 *
 * <pre>
 * QUERY  {path}                        search (generic)                     read
 * GET    {path}/new                    a new schedule's values (generic)    read
 * GET    {path}/{id}                   one (generic)                        read
 * GET    {path}/{id}/history           audit entries (generic)              + audit.history.read
 * POST   {path}                        create                     201       manage
 * PATCH  {path}/{id}                   change { version, field: value }     manage
 * DELETE {path}/{id}?version=N         soft delete                204       manage
 * POST   {path}/{id}/run-now           { parameters? }: run now, as the caller (runNow)   run
 * GET    {path}/{id}/preview?count=    next fire times (the preview tab)    read
 * QUERY  /scheduler/runs               the company's runs (generic, read only; GET /{id} too)
 * POST   /scheduler/preview            next fire times of an unsaved schedule   manage
 * GET    /scheduler/job-types          what the company may schedule       read
 * </pre>
 *
 * Permissions: read / manage / run are scheduler.schedule.read, .manage, .run,
 * held in the request's company. Writes and run-now answer with the schedule as GET shows it.
 */
public class SchedulingController {

  public static final String PATH = "/scheduler/schedules";
  public static final String RUNS_PATH = "/scheduler/runs";

  /** Run now: a JSON parameters object may replace the schedule's for this run. */
  static final ResourceAction RUN_NOW = ResourceAction.onRecord(SchedulingService.RUN_NOW).post("/run-now")
      .permission(SchedulingService.RUN).param(ActionParam.json("parameters")).confirm();

  private final SchedulingService service;
  private final EntityEndpoints entities;

  public SchedulingController(SchedulingService service, EntityEndpoints entities) {
    this.service = service;
    this.entities = entities;
  }

  public void register(Routes routes) {
    schedules(routes);
    runs(routes);

    routes.post("/scheduler/preview", ctx -> ctx.json(service.previewDraft(RequestContexts.require(ctx),
        JsonBodies.read(ctx, JsonNode.class))));
    routes.get("/scheduler/job-types", ctx -> ctx.json(service.jobTypes(RequestContexts.require(ctx))));
  }

  private void schedules(Routes routes) {
    String path = PATH;
    EntityDefinition<Schedule> def = Schedule.DEF;
    entities.register(routes, path, def, "scheduler.schedule", EntityEndpoints.Action.READ);
    // same path and body shape as the generic writes, so the generic form serves them (§23.3)
    entities.writes(routes, path, def, SchedulingService.MANAGE, service::createSchedule, service::updateSchedule);
    entities.declareWrite(def, EntityEndpoints.Action.DELETE, SchedulingService.MANAGE);
    entities.rules(def, service);
    entities.action(def, RUN_NOW);
    entities.layout(def, RecordLayout.of(def)
        .section("general", 2, Schedule.NAME, Schedule.DESCRIPTION, Schedule.JOB_KEY, Schedule.IS_ENABLED)
        .section("timing", 2, Schedule.SCHEDULE_TYPE, Schedule.CRON_EXPRESSION, Schedule.INTERVAL,
            Schedule.TIME_ZONE, Schedule.START_AT, Schedule.END_AT)
        .section("parameters", 1, Schedule.PARAMETERS)
        .section("execution", 2, Schedule.MISFIRE_POLICY, Schedule.MISFIRE_THRESHOLD_SECONDS,
            Schedule.TIMEOUT_SECONDS, Schedule.MAX_RETRIES, Schedule.RETRY_BACKOFF_SECONDS)
        .section("state", 2, Schedule.NEXT_RUN_AT, Schedule.LAST_RUN_AT, Schedule.LAST_STATUS,
            Schedule.RETRY_ATTEMPT, Schedule.RUNNING_ON, Schedule.RUNNING_UNTIL)
        .promoted(Schedule.JOB_KEY, Schedule.SCHEDULE_TYPE, Schedule.NEXT_RUN_AT, Schedule.LAST_STATUS)
        .additional(Schedule.MISFIRE_THRESHOLD_SECONDS, Schedule.RETRY_BACKOFF_SECONDS, Schedule.RETRY_ATTEMPT,
            Schedule.RUNNING_UNTIL)
        .visibleWhen(Schedule.CRON_EXPRESSION, Schedule.SCHEDULE_TYPE, ScheduleType.CRON.name())
        .visibleWhen(Schedule.INTERVAL, Schedule.SCHEDULE_TYPE, ScheduleType.INTERVAL.name())
        .collection(Schedule.RUNS_REL, c -> c.columns(ScheduleRun.TRIGGER, ScheduleRun.STATUS,
            ScheduleRun.SCHEDULED_FOR, ScheduleRun.STARTED_AT, ScheduleRun.FINISHED_AT, ScheduleRun.DURATION_MS,
            ScheduleRun.RESULT_SUMMARY, ScheduleRun.ERROR_MESSAGE))
        // GET {path}/{id}/preview; the texts the tab shows
        .customTab("preview", "nextRuns", "at", "local", "none"));

    routes.delete(path + "/{id}", ctx -> {
      service.deleteSchedule(RequestContexts.require(ctx), RequestParams.id(ctx, "Schedule"),
          RequestParams.optionalInteger(ctx, "version", 0, Integer.MAX_VALUE));
      ctx.status(204);
    });
    routes.post(path + "/{id}/run-now", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "Schedule");
      service.runNow(rc, id, ctx.body().isBlank() ? null : JsonBodies.read(ctx, JsonNode.class));
      ctx.json(entities.read(rc, def, id).orElseThrow());
    });
    routes.get(path + "/{id}/preview", ctx -> ctx.json(service.previewSchedule(RequestContexts.require(ctx),
        RequestParams.id(ctx, "Schedule"), RequestParams.integer(ctx, "count", 10, 1, 50))));
  }

  private void runs(Routes routes) {
    EntityDefinition<ScheduleRun> def = ScheduleRun.DEF;
    entities.register(routes, RUNS_PATH, def, "scheduler.schedule", EntityEndpoints.Action.READ);
    entities.layout(def, RecordLayout.of(def)
        .section("general", 2, ScheduleRun.SCHEDULE_ID, ScheduleRun.JOB_KEY, ScheduleRun.TRIGGER,
            ScheduleRun.REQUESTED_BY, ScheduleRun.STATUS, ScheduleRun.ATTEMPT)
        .section("timing", 2, ScheduleRun.SCHEDULED_FOR, ScheduleRun.CREATED_AT, ScheduleRun.STARTED_AT,
            ScheduleRun.FINISHED_AT, ScheduleRun.DURATION_MS, ScheduleRun.INSTANCE_ID)
        .section("result", 1, ScheduleRun.RESULT_SUMMARY, ScheduleRun.ERROR_MESSAGE, ScheduleRun.ERROR_DETAIL,
            ScheduleRun.PARAMETERS_OVERRIDE)
        .promoted(ScheduleRun.SCHEDULE_ID, ScheduleRun.STATUS, ScheduleRun.SCHEDULED_FOR)
        .withoutHistory());
  }
}
