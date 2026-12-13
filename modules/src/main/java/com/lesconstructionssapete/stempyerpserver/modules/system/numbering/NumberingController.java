package com.lesconstructionssapete.stempyerpserver.modules.system.numbering;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * HTTP for the numbering admin API (docs/API_GUIDE.md, "Document numbering"):
 *
 * <pre>
 * QUERY  /numbering/series                          search (generic)                   numbering.series.read
 * GET    /numbering/series/new                      a new series' values (generic)     numbering.series.read
 * GET    /numbering/series/{id}                     one (generic)                      numbering.series.read
 * GET    /numbering/series/{id}/history             audit entries (generic)            + audit.history.read
 * POST   /numbering/series                          create                 201         numbering.series.manage
 * PATCH  /numbering/series/{id}                     change { version, field: value }   numbering.series.manage
 * DELETE /numbering/series/{id}?version=N           soft delete (unused, not the default)  204
 * POST   /numbering/series/{id}/counters/set-next   { params?, nextNumber }: move a counter up
 * GET    /numbering/series/{id}/counters            counters with their next number as printed
 * QUERY  /numbering/counters                        every counter (generic, read only)
 * GET    /numbering/document-types                  what can be numbered, and with which parameters
 * </pre>
 *
 * Writes and set-next answer with the series as GET shows it. A series that
 * has issued numbers is never deleted: disable it ({@code isEnabled: false}).
 */
public class NumberingController {

  public static final String PATH = "/numbering/series";
  public static final String COUNTERS_PATH = "/numbering/counters";

  /**
   * The counter of a series without parameters (the only kind today): its
   * next number. A series with parameters doesn't offer it
   * (canSetNextWithoutParams).
   */
  static ResourceAction setNext(NumberingService service) {
    return ResourceAction.onRecord("setNext").post("/counters/set-next").permission(NumberingService.MANAGE)
        .param(ActionParam.integer("nextNumber").required().min("1").max(String.valueOf(SeriesForm.MAX_NUMBER)))
        .when(service::canSetNextWithoutParams);
  }

  private final NumberingService service;
  private final EntityEndpoints entities;

  public NumberingController(NumberingService service, EntityEndpoints entities) {
    this.service = service;
    this.entities = entities;
  }

  public void register(Routes routes) {
    entities.register(routes, PATH, NumberSeries.DEF, "numbering.series", EntityEndpoints.Action.READ);
    // Same path and body shape as the generic writes, so the generic form serves
    // them (§23.3).
    entities.writes(routes, PATH, NumberSeries.DEF, NumberingService.MANAGE, service::createSeries,
        service::updateSeries);
    entities.declareWrite(NumberSeries.DEF, EntityEndpoints.Action.DELETE, NumberingService.MANAGE);
    entities.rules(NumberSeries.DEF, service);
    entities.register(routes, COUNTERS_PATH, NumberSeriesCounter.DEF, "numbering.series", Action.READ);
    entities.registerQuery(routes, COUNTERS_PATH, NumberSeriesCounter.DEF, "numbering.series");
    entities.action(NumberSeries.DEF, setNext(service));
    entities.layout(NumberSeries.DEF, RecordLayout.of(NumberSeries.DEF)
        .section("general", 2, NumberSeries.DOCUMENT_TYPE, NumberSeries.CODE, NumberSeries.DESCRIPTION)
        .section("numbering", 2, NumberSeries.PATTERN, NumberSeries.MODE, NumberSeries.START_VALUE,
            NumberSeries.IS_DEFAULT, NumberSeries.IS_ENABLED)
        .promoted(NumberSeries.DOCUMENT_TYPE, NumberSeries.PATTERN)
        .collection(NumberSeries.COUNTERS_REL, c -> c
            .columns(NumberSeriesCounter.SCOPE, NumberSeriesCounter.LAST_NUMBER, NumberSeriesCounter.UPDATED_AT)));

    routes.delete(PATH + "/{id}", ctx -> {
      service.deleteSeries(RequestContexts.require(ctx), RequestParams.id(ctx, "Number series"),
          RequestParams.optionalInteger(ctx, "version", 0, Integer.MAX_VALUE));
      ctx.status(204);
    });
    routes.post(PATH + "/{id}/counters/set-next", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "Number series");
      service.setNextNumber(rc, id, JsonBodies.read(ctx, JsonNode.class));
      ctx.json(entities.read(rc, NumberSeries.DEF, id).orElseThrow());
    });
    routes.get(PATH + "/{id}/counters", ctx -> ctx.json(service.counters(RequestContexts.require(ctx),
        RequestParams.id(ctx, "Number series"))));
    routes.get("/numbering/document-types", ctx -> ctx.json(service.documentTypes(RequestContexts.require(ctx))));
  }
}
