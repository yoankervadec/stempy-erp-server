package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.ErpException;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * HTTP for workstations (docs/API_GUIDE.md §14, docs/ARCHITECTURE.md §36):
 *
 * <pre>
 * QUERY  {path}, GET {path}/new, GET / PATCH / DELETE {path}/{id}, POST {path}, history   generic, devices.workstation.*
 * GET    {path}/current           the row this computer's X-Device-Key is paired to, or 404 DEVICE_NOT_PAIRED
 * POST   {path}/current/test-print  the receipt printer's test page -&gt; {printer, columns, plain, escpos}
 * POST   {path}/{id}/pair         {version, installId, host, platform, clientVersion} -&gt; {deviceKey, workstation}
 *                                 devices.workstation.pair; run on the computer being paired
 * POST   {path}/{id}/unpair       drops the key, from any computer  -&gt; the row      devices.workstation.pair
 * </pre>
 *
 * {path} = /devices/workstations. Answers carry the row as GET shows it, with _refs and _meta.
 */
public class WorkstationController {

  public static final String PATH = "/devices/workstations";

  /** No params: the client fills the body itself (installId, host, platform, its version), an override. */
  static final ResourceAction PAIR = ResourceAction.onRecord(WorkstationService.PAIR_ACTION).post("/pair")
      .permission(WorkstationService.PAIR).confirm();
  static final ResourceAction UNPAIR = ResourceAction.onRecord(WorkstationService.UNPAIR_ACTION).post("/unpair")
      .permission(WorkstationService.PAIR).confirm()
      .when(row -> Boolean.TRUE.equals(row.get(Workstation.PAIRED.name())));

  private final WorkstationService service;
  private final EntityEndpoints entities;

  public WorkstationController(WorkstationService service, EntityEndpoints entities) {
    this.service = service;
    this.entities = entities;
  }

  public void register(Routes routes) {
    // before the generic {id} routes, so "current" isn't read as an id
    routes.get(PATH + "/current", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = service.current(rc, DeviceKeys.fromRequest(ctx).orElse(null));
      ctx.json(row(rc, id));
    });
    routes.post(PATH + "/current/test-print", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      ctx.json(service.testPrint(rc, DeviceKeys.fromRequest(ctx).orElse(null)));
    });

    entities.register(routes, PATH, Workstation.DEF, WorkstationService.PERMISSION);
    entities.rules(Workstation.DEF, service);
    entities.action(Workstation.DEF, PAIR);
    entities.action(Workstation.DEF, UNPAIR);
    entities.layout(Workstation.DEF, RecordLayout.of(Workstation.DEF)
        .section("general", 2, Workstation.CODE, Workstation.DESCRIPTION, Workstation.SITE_ID, Workstation.IS_ENABLED)
        .section("peripherals", 2, Workstation.RECEIPT_PRINTER_QUEUE, Workstation.RECEIPT_PRINTER_ADDRESS,
            Workstation.RECEIPT_PRINTER_WIDTH,
            Workstation.CASH_DRAWER, Workstation.CUSTOMER_DISPLAY, Workstation.PAYMENT_TERMINAL_ADDRESS,
            Workstation.PAYMENT_TERMINAL_ID, Workstation.LABEL_PRINTER_ADDRESS)
        .section("pairing", 2, Workstation.PAIRED, Workstation.PAIRED_HOST, Workstation.PAIRED_PLATFORM,
            Workstation.CLIENT_VERSION, Workstation.PAIRED_AT, Workstation.LAST_SEEN_AT)
        .promoted(Workstation.PAIRED, Workstation.PAIRED_HOST));

    routes.post(PATH + "/{id}/pair", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "Workstation");
      WorkstationService.PairResult result;
      try {
        result = service.pair(rc, id, JsonBodies.read(ctx, JsonNode.class));
      } catch (ErpException e) {
        throw entities.withCurrent(e, rc, Workstation.DEF, id); // a 409 VERSION_CONFLICT carries the row
      }
      Map<String, Object> answer = new LinkedHashMap<>();
      answer.put("deviceKey", result.deviceKey());
      answer.put("workstation", row(rc, id));
      ctx.header("Cache-Control", "no-store"); // the body holds a credential
      ctx.json(answer);
    });
    routes.post(PATH + "/{id}/unpair", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "Workstation");
      service.unpair(rc, id);
      ctx.json(row(rc, id));
    });
  }

  /** The row as GET {path}/{id} shows it. */
  private Map<String, Object> row(RequestContext rc, long id) {
    return entities.decorate(rc, Workstation.DEF, entities.read(rc, Workstation.DEF, id).orElseThrow(), Map.of());
  }
}
