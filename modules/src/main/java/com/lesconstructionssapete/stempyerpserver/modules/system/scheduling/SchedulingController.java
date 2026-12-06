package com.lesconstructionssapete.stempyerpserver.modules.system.scheduling;


import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.RunStatus;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;


/**
 * HTTP for the scheduler admin API (docs/API_GUIDE.md, "Scheduler"):
 *
 * <pre>
 * GET    /scheduler/job-types                      what can be scheduled
 * GET    /scheduler/schedules?scope=&amp;limit=&amp;offset=  list (scope COMPANY | SYSTEM, default both visible)
 * POST   /scheduler/schedules                      create                          201 + Location
 * GET    /scheduler/schedules/{id}                 one
 * PATCH  /scheduler/schedules/{id}                 change { version, field: value }
 * DELETE /scheduler/schedules/{id}?version=N       soft delete                     204
 * GET    /scheduler/schedules/{id}/preview?count=  next fire times
 * POST   /scheduler/preview                        next fire times of an unsaved schedule
 * POST   /scheduler/schedules/{id}/runs            run now, as the caller           202 + Location
 * GET    /scheduler/runs?scheduleId=&amp;status=&amp;limit=&amp;offset=   history, newest first
 * GET    /scheduler/runs/{id}                      one run (poll it after "run now")
 * </pre>
 */
public class SchedulingController {

  private final SchedulingService service;

  public SchedulingController(SchedulingService service) {
    this.service = service;
  }

  public void register(Routes routes) {
    routes.get("/scheduler/job-types", ctx -> ctx.json(service.jobTypes(RequestContexts.require(ctx))));

    routes.get("/scheduler/schedules", ctx -> ctx.json(service.listSchedules(RequestContexts.require(ctx),
        RequestParams.optionalEnum(ctx, "scope", ScheduleScope.class), RequestParams.page(ctx))));
    routes.post("/scheduler/schedules", ctx -> {
      var created = service.createSchedule(RequestContexts.require(ctx), JsonBodies.read(ctx, JsonNode.class));
      ctx.status(201).header("Location", "/scheduler/schedules/" + created.id()).json(created);
    });
    routes.get("/scheduler/schedules/{id}", ctx -> ctx.json(service.getSchedule(RequestContexts.require(ctx),
        RequestParams.id(ctx, "Schedule"))));
    routes.patch("/scheduler/schedules/{id}", ctx -> ctx.json(service.updateSchedule(RequestContexts.require(ctx),
        RequestParams.id(ctx, "Schedule"), JsonBodies.read(ctx, JsonNode.class))));
    routes.delete("/scheduler/schedules/{id}", ctx -> {
      service.deleteSchedule(RequestContexts.require(ctx), RequestParams.id(ctx, "Schedule"),
          RequestParams.optionalInteger(ctx, "version", 0, Integer.MAX_VALUE));
      ctx.status(204);
    });

    routes.get("/scheduler/schedules/{id}/history", ctx -> ctx.json(service.scheduleHistory(
        RequestContexts.require(ctx), RequestParams.id(ctx, "Schedule"), RequestParams.page(ctx))));
    routes.get("/scheduler/schedules/{id}/preview", ctx -> ctx.json(service.previewSchedule(
        RequestContexts.require(ctx), RequestParams.id(ctx, "Schedule"), RequestParams.integer(ctx, "count", 10, 1, 50))));
    routes.post("/scheduler/preview", ctx -> ctx.json(service.previewDraft(RequestContexts.require(ctx),
        JsonBodies.read(ctx, JsonNode.class))));

    routes.post("/scheduler/schedules/{id}/runs", ctx -> {
      JsonNode body = ctx.body().isBlank() ? null : JsonBodies.read(ctx, JsonNode.class);
      var run = service.requestRun(RequestContexts.require(ctx), RequestParams.id(ctx, "Schedule"), body);
      ctx.status(202).header("Location", "/scheduler/runs/" + run.id()).json(run);
    });
    routes.get("/scheduler/runs", ctx -> ctx.json(service.listRuns(RequestContexts.require(ctx),
        RequestParams.optionalLong(ctx, "scheduleId"), RequestParams.optionalEnum(ctx, "status", RunStatus.class),
        RequestParams.page(ctx))));
    routes.get("/scheduler/runs/{id}", ctx -> ctx.json(service.getRun(RequestContexts.require(ctx),
        RequestParams.id(ctx, "Run"))));
  }









}
