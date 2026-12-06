package com.lesconstructionssapete.stempyerpserver.modules.system.numbering;


import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;


/**
 * HTTP for the numbering admin API (docs/API_GUIDE.md, "Document numbering"):
 *
 * <pre>
 * GET    /numbering/document-types                          what can be numbered, and with which parameters
 * GET    /numbering/series?documentType=&amp;limit=&amp;offset=     the company's series
 * POST   /numbering/series                                  create                     201 + Location
 * GET    /numbering/series/{id}                             one
 * PATCH  /numbering/series/{id}                             change { version, field: value }
 * DELETE /numbering/series/{id}?version=N                   soft delete (unused, not the default)  204
 * GET    /numbering/series/{id}/counters                    counters and the next number of each
 * POST   /numbering/series/{id}/counters/set-next           { params, nextNumber }: move a counter up
 * GET    /numbering/series/{id}/history                     audit entries, newest first
 * </pre>
 *
 * A series that has issued numbers is never deleted: disable it ({@code isEnabled: false}).
 */
public class NumberingController {

  private final NumberingService service;

  public NumberingController(NumberingService service) {
    this.service = service;
  }

  public void register(Routes routes) {
    routes.get("/numbering/document-types", ctx -> ctx.json(service.documentTypes(RequestContexts.require(ctx))));

    routes.get("/numbering/series", ctx -> ctx.json(service.listSeries(RequestContexts.require(ctx),
        RequestParams.optionalString(ctx, "documentType"), RequestParams.page(ctx))));
    routes.post("/numbering/series", ctx -> {
      var created = service.createSeries(RequestContexts.require(ctx), JsonBodies.read(ctx, JsonNode.class));
      ctx.status(201).header("Location", "/numbering/series/" + created.id()).json(created);
    });
    routes.get("/numbering/series/{id}", ctx -> ctx.json(service.getSeries(RequestContexts.require(ctx), RequestParams.id(ctx, "Number series"))));
    routes.patch("/numbering/series/{id}", ctx -> ctx.json(service.updateSeries(RequestContexts.require(ctx),
        RequestParams.id(ctx, "Number series"), JsonBodies.read(ctx, JsonNode.class))));

    routes.get("/numbering/series/{id}/counters", ctx -> ctx.json(service.counters(RequestContexts.require(ctx),
        RequestParams.id(ctx, "Number series"))));
    routes.post("/numbering/series/{id}/counters/set-next", ctx -> ctx.json(service.setNextNumber(
        RequestContexts.require(ctx), RequestParams.id(ctx, "Number series"), JsonBodies.read(ctx, JsonNode.class))));

    routes.delete("/numbering/series/{id}", ctx -> {
      service.deleteSeries(RequestContexts.require(ctx), RequestParams.id(ctx, "Number series"),
          RequestParams.optionalInteger(ctx, "version", 0, Integer.MAX_VALUE));
      ctx.status(204);
    });
    routes.get("/numbering/series/{id}/history", ctx -> ctx.json(service.seriesHistory(
        RequestContexts.require(ctx), RequestParams.id(ctx, "Number series"), RequestParams.page(ctx))));
  }






}
