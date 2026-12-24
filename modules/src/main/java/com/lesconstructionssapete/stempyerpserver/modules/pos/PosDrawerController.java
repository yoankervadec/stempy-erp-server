package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

import io.javalin.http.Context;

/**
 * The drawer at the till (docs/ARCHITECTURE.md §33.3, §33.15 step 4b), with a
 * POS session's token and its workstation's X-Device-Key; the register is the
 * workstation's:
 *
 * GET  /pos/drawer                 pos.sale.make        the register, its open session, the float left
 * POST /pos/drawer/open            pos.session.open     {openingFloat} -> 200 the drawer, and its kick
 * POST /pos/drawer/drops           pos.cash.drop        {amount, note} -> 201 the movement
 * POST /pos/drawer/paid-ins        pos.cash.paidIn      {amount, reasonCode, note}
 * POST /pos/drawer/paid-outs       pos.cash.paidOut     {amount, reasonCode, note, approval}
 * POST /pos/drawer/no-sales        pos.cash.noSale      {reasonCode, note, approval}
 *      (the four: Idempotency-Key optional; a replay answers 201 with Idempotent-Replayed: true)
 *      (a paid out and a no sale: or an approval, TillApprovals; the route checks pos.sale.make first)
 *      (each answers its print too: the drawer's kick, and a slip to sign but for a no sale)
 * GET  /pos/drawer/x-report        pos.report.read      the open session so far
 * GET  /pos/drawer/movements       pos.sale.make        the open session's movements, no totals -> {data}
 * POST /pos/drawer/close/kick      pos.session.close    opens the drawer for the count -> {layout, printer, escpos}
 * POST /pos/drawer/close           pos.session.close    {counts, closingFloat} -> 200 the Z report
 * GET  /pos/drawer/last-report     pos.report.read      the last Z report, to print again
 *      (the three reports carry their print: layout, printer, escpos)
 *
 * In the back office: GET /pos/sessions/{id}/report (posAdmin.session.read),
 * any session's X or Z report. The permission is checked first, before the
 * body is read.
 */
public class PosDrawerController {

  public static final String DRAWER_PATH = "/pos/drawer";
  public static final String SESSIONS_PATH = "/pos/sessions";
  public static final String REPLAYED_HEADER = "Idempotent-Replayed";

  static final String OPEN = "pos.session.open";
  static final String CLOSE = "pos.session.close";
  static final String DROP = "pos.cash.drop";
  static final String PAID_IN = "pos.cash.paidIn";
  static final String PAID_OUT = "pos.cash.paidOut";
  static final String NO_SALE = "pos.cash.noSale";
  static final String REPORT = "pos.report.read";
  /** The back office's: sessions, their movements and reports (posAdmin.session.read). */
  static final String SESSION_ADMIN = "posAdmin.session";

  private final PosDrawerService service;
  private final PermissionChecker permissions;

  public PosDrawerController(PosDrawerService service, PermissionChecker permissions) {
    this.service = service;
    this.permissions = permissions;
  }

  public void register(Routes routes) {
    routes.get(DRAWER_PATH, ctx -> {
      RequestContext rc = require(ctx, PosService.SIGN_IN);
      ctx.json(service.state(rc, deviceKey(ctx)));
    });
    routes.post(DRAWER_PATH + "/open", ctx -> {
      RequestContext rc = require(ctx, OPEN);
      ctx.json(service.open(rc, deviceKey(ctx), body(ctx)));
    });
    movement(routes, "/drops", DROP, CashMovementKind.DROP);
    movement(routes, "/paid-ins", PAID_IN, CashMovementKind.PAID_IN);
    // a paid out and a no sale may be approved (§33.15 step 4f): the service checks their permission
    movement(routes, "/paid-outs", PosService.SIGN_IN, CashMovementKind.PAID_OUT);
    movement(routes, "/no-sales", PosService.SIGN_IN, CashMovementKind.NO_SALE);
    routes.get(DRAWER_PATH + "/movements", ctx -> {
      RequestContext rc = require(ctx, PosService.SIGN_IN);
      ctx.json(Map.of("data", service.movements(rc, deviceKey(ctx))));
    });
    routes.get(DRAWER_PATH + "/x-report", ctx -> {
      RequestContext rc = require(ctx, REPORT);
      ctx.json(service.xReport(rc, deviceKey(ctx)));
    });
    routes.post(DRAWER_PATH + "/close/kick", ctx -> {
      RequestContext rc = require(ctx, CLOSE);
      ctx.json(service.kickForCount(rc, deviceKey(ctx)));
    });
    routes.post(DRAWER_PATH + "/close", ctx -> {
      RequestContext rc = require(ctx, CLOSE);
      ctx.json(service.close(rc, deviceKey(ctx), body(ctx)));
    });
    routes.get(DRAWER_PATH + "/last-report", ctx -> {
      RequestContext rc = require(ctx, REPORT);
      ctx.json(service.lastReport(rc, deviceKey(ctx)));
    });
    routes.get(SESSIONS_PATH + "/{id}/report", ctx -> {
      RequestContext rc = require(ctx, SESSION_ADMIN + ".read");
      ctx.json(service.report(rc, RequestParams.id(ctx, "Session")));
    });
  }

  private void movement(Routes routes, String path, String permission, CashMovementKind kind) {
    routes.post(DRAWER_PATH + path, ctx -> {
      RequestContext rc = require(ctx, permission);
      var recorded = service.movement(rc, deviceKey(ctx), kind, body(ctx), ctx.header(IdempotencyKey.HEADER));
      if (recorded.replayed()) {
        ctx.header(REPLAYED_HEADER, "true");
      }
      ctx.status(201).json(recorded.movement());
    });
  }

  private RequestContext require(Context ctx, String permission) {
    RequestContext rc = RequestContexts.require(ctx);
    permissions.require(rc, permission);
    return rc;
  }

  private static String deviceKey(Context ctx) {
    return DeviceKeys.fromRequest(ctx).orElse(null);
  }

  private static JsonNode body(Context ctx) {
    return ctx.body().isBlank() ? null : JsonBodies.read(ctx, JsonNode.class);
  }
}
