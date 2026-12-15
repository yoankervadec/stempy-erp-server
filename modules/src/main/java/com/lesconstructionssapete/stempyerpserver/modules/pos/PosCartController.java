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
 * The cart at the till (docs/ARCHITECTURE.md §33.4, §33.15 step 4c), with a
 * POS session's token and its workstation's X-Device-Key; every route needs
 * pos.sale.make, checked before the body is read:
 *
 * POST  /pos/carts                 {customerId, salesStaffId, note, lines} -> 201 {cart, warnings}
 * GET   /pos/carts/current         the register's open cart (404 NO_OPEN_CART)
 * GET   /pos/carts/suspended       the store's suspended carts
 * GET   /pos/carts/{id}            a cart of the store
 * PATCH /pos/carts/{id}            a document change: version, header fields, lines
 * POST  /pos/carts/{id}/scans      {scans: [{code, quantity}]} -> {cart, warnings, rejected};
 *                                  Idempotency-Key optional (a replay: Idempotent-Replayed: true)
 * POST  /pos/carts/{id}/suspend    {note, version}
 * POST  /pos/carts/{id}/resume
 * POST  /pos/carts/{id}/void       {reasonCode, note, version}: with lines, pos.transaction.void too
 * GET   /pos/catalog?cursor=       the register catalog (§33.17)
 *
 * In the back office, /pos/transactions and /pos/transaction-lines are
 * read-only entity routes (posAdmin.transaction.read), registered by PosModule.
 */
public class PosCartController {

  public static final String CARTS_PATH = "/pos/carts";
  public static final String CATALOG_PATH = "/pos/catalog";

  private final PosCartService carts;
  private final PosCatalogService catalog;
  private final PermissionChecker permissions;

  public PosCartController(PosCartService carts, PosCatalogService catalog, PermissionChecker permissions) {
    this.carts = carts;
    this.catalog = catalog;
    this.permissions = permissions;
  }

  public void register(Routes routes) {
    String one = CARTS_PATH + "/{id}";
    routes.post(CARTS_PATH, ctx -> {
      RequestContext rc = require(ctx);
      ctx.status(201).json(carts.start(rc, deviceKey(ctx), body(ctx)));
    });
    routes.get(CARTS_PATH + "/current", ctx -> ctx.json(carts.current(require(ctx), deviceKey(ctx))));
    routes.get(CARTS_PATH + "/suspended", ctx -> ctx.json(Map.of("data",
        carts.suspended(require(ctx), deviceKey(ctx)))));
    routes.get(one, ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(carts.get(rc, deviceKey(ctx), id(ctx)));
    });
    routes.patch(one, ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(carts.update(rc, deviceKey(ctx), id(ctx), body(ctx)));
    });
    routes.post(one + "/scans", ctx -> {
      RequestContext rc = require(ctx);
      var scanned = carts.scan(rc, deviceKey(ctx), id(ctx), body(ctx), ctx.header(IdempotencyKey.HEADER));
      if (scanned.replayed()) {
        ctx.header(PosDrawerController.REPLAYED_HEADER, "true");
      }
      ctx.json(scanned.answer());
    });
    routes.post(one + "/suspend", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(carts.suspend(rc, deviceKey(ctx), id(ctx), body(ctx)));
    });
    routes.post(one + "/resume", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(carts.resume(rc, deviceKey(ctx), id(ctx)));
    });
    routes.post(one + "/void", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(carts.voidCart(rc, deviceKey(ctx), id(ctx), body(ctx)));
    });
    routes.get(CATALOG_PATH, ctx -> ctx.json(catalog.page(require(ctx), ctx.queryParam("cursor"))));
  }

  private RequestContext require(Context ctx) {
    RequestContext rc = RequestContexts.require(ctx);
    permissions.require(rc, PosService.SIGN_IN);
    return rc;
  }

  private static long id(Context ctx) {
    return RequestParams.id(ctx, "Cart");
  }

  private static String deviceKey(Context ctx) {
    return DeviceKeys.fromRequest(ctx).orElse(null);
  }

  private static JsonNode body(Context ctx) {
    return ctx.body().isBlank() ? null : JsonBodies.read(ctx, JsonNode.class);
  }
}
