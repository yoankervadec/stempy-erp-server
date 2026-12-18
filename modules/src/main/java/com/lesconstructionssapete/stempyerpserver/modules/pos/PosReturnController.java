package com.lesconstructionssapete.stempyerpserver.modules.pos;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

import io.javalin.http.Context;

/**
 * The receipts a return starts from (docs/ARCHITECTURE.md §33.10). The till's
 * routes take a POS session's token and the workstation's X-Device-Key, and
 * pos.sale.make:
 *
 * <pre>
 * GET  /pos/receipts                 ?receiptNo=&amp;customerId=&amp;date=&amp;total=&amp;limit= -> {data}
 * GET  /pos/receipts/{id}            -> {receipt, late, lines: [{..., remaining, refundable}]}
 * POST /pos/receipts/{id}/post-void  {reasonCode, approval} -> 201 {cart, checkout, warnings}
 * </pre>
 *
 * The lines go back with POST /pos/carts/{id}/returns (PosCartController);
 * a post-void (§33.15 step 5b) opens a cart bringing the whole receipt back
 * (PosCartService.postVoid).
 */
public class PosReturnController {

  public static final String RECEIPTS_PATH = "/pos/receipts";

  private final PosCartService carts;
  private final PosReturnService returns;
  private final PermissionChecker permissions;

  public PosReturnController(PosCartService carts, PosReturnService returns, PermissionChecker permissions) {
    this.carts = carts;
    this.returns = returns;
    this.permissions = permissions;
  }

  public void register(Routes routes) {
    routes.get(RECEIPTS_PATH, ctx -> ctx.json(returns.search(require(ctx), deviceKey(ctx), ctx::queryParam)));
    routes.get(RECEIPTS_PATH + "/{id}", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(returns.receipt(rc, deviceKey(ctx), RequestParams.id(ctx, "Receipt")));
    });
    routes.post(RECEIPTS_PATH + "/{id}/post-void", ctx -> {
      RequestContext rc = require(ctx);
      long id = RequestParams.id(ctx, "Receipt");
      JsonNode body = ctx.body().isBlank() ? null : JsonBodies.read(ctx, JsonNode.class);
      ctx.status(201).json(carts.postVoid(rc, deviceKey(ctx), id, body));
    });
  }

  private RequestContext require(Context ctx) {
    RequestContext rc = RequestContexts.require(ctx);
    permissions.require(rc, PosService.SIGN_IN);
    return rc;
  }

  private static String deviceKey(Context ctx) {
    return DeviceKeys.fromRequest(ctx).orElse(null);
  }
}
