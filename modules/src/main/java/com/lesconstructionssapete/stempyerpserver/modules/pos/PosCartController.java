package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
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
 * GET   /pos/carts/quotes          the company's saved quotes: quoteNo, customerId, from, to, limit
 * GET   /pos/carts/{id}            a cart of the store
 * PATCH /pos/carts/{id}            a document change: version, header fields, lines
 * POST  /pos/carts/{id}/scans      {scans: [{code, quantity}], approval} -> {cart, warnings, rejected};
 *                                  Idempotency-Key optional (a replay: Idempotent-Replayed: true)
 * POST  /pos/carts/{id}/returns    {lines: [{lineId, quantity, locationId}], version, approval}: lines of
 *                                  completed receipts brought back (pos.return.make, pos.return.late)
 * POST  /pos/carts/{id}/price-adjustments {lines: [{lineId}], version, approval}: the drop in price of lines of
 *                                  completed receipts credited (pos.price.adjust)
 * POST  /pos/carts/{id}/suspend    {note, version}
 * POST  /pos/carts/{id}/quote      {note, version}: the quote saved, numbered (§33.15 step 9c)
 * POST  /pos/carts/{id}/resume     {approval}: a suspended cart of the store, or a quote of any store
 * POST  /pos/carts/{id}/void       {reasonCode, note, version}: with lines, pos.transaction.void too
 * POST  /pos/carts/{id}/payments   {tenderTypeId, amount, reference, bank, cardLast4} -> {cart, checkout, warnings};
 *                                  Idempotency-Key optional
 * POST  /pos/carts/{id}/payments/{paymentId}/void
 * POST  /pos/carts/{id}/complete   {version}: the paid cart posted, its receipt numbered; Idempotency-Key optional
 * GET   /pos/catalog?cursor=       the register catalog (§33.17)
 *
 * In the back office, /pos/active-carts (the live ones), /pos/transactions
 * (the finished ones), the live lines and the finished payments are read-only
 * routes
 * (posAdmin.transaction.read), registered by PosModule.
 */
public class PosCartController {

  public static final String CARTS_PATH = "/pos/carts";
  public static final String CATALOG_PATH = "/pos/catalog";

  private final PosCartService carts;
  private final PosCheckoutService checkout;
  private final PosCatalogService catalog;
  private final PosPickupService pickups;
  private final PosOrderChangeService changes;
  private final PermissionChecker permissions;

  public PosCartController(PosCartService carts, PosCheckoutService checkout, PosCatalogService catalog,
      PosPickupService pickups, PosOrderChangeService changes, PermissionChecker permissions) {
    this.changes = changes;
    this.carts = carts;
    this.checkout = checkout;
    this.catalog = catalog;
    this.pickups = pickups;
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
    routes.get(CARTS_PATH + "/quotes", ctx -> ctx.json(carts.quotes(require(ctx), deviceKey(ctx),
        ctx::queryParam)));
    routes.get(CARTS_PATH + "/pickup", ctx -> {
      String orderId = ctx.queryParam("orderId");
      Long id = null;
      if (orderId != null) {
        try {
          id = Long.parseLong(orderId.strip());
        } catch (NumberFormatException e) {
          throw ValidationFailedException.field("orderId", "INVALID_VALUE", "must be an id");
        }
      }
      ctx.json(pickups.order(require(ctx), deviceKey(ctx), ctx.queryParam("orderNo"), id));
    });
    routes.post(one + "/pickup", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(pickups.pickup(rc, deviceKey(ctx), id(ctx), body(ctx)));
    });
    routes.post(one + "/order-change", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(changes.change(rc, deviceKey(ctx), id(ctx), body(ctx)));
    });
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
    routes.post(one + "/returns", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(carts.returns(rc, deviceKey(ctx), id(ctx), body(ctx)));
    });
    routes.post(one + "/price-adjustments", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(carts.priceAdjustments(rc, deviceKey(ctx), id(ctx), body(ctx)));
    });
    routes.post(one + "/suspend", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(carts.suspend(rc, deviceKey(ctx), id(ctx), body(ctx)));
    });
    routes.post(one + "/quote", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(carts.saveQuote(rc, deviceKey(ctx), id(ctx), body(ctx)));
    });
    routes.post(one + "/resume", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(carts.resume(rc, deviceKey(ctx), id(ctx), body(ctx)));
    });
    routes.post(one + "/void", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(carts.voidCart(rc, deviceKey(ctx), id(ctx), body(ctx)));
    });
    routes.post(one + "/payments", ctx -> {
      RequestContext rc = require(ctx);
      reply(ctx, checkout.pay(rc, deviceKey(ctx), id(ctx), body(ctx), ctx.header(IdempotencyKey.HEADER)));
    });
    routes.get(one + "/payments/{paymentId}", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(checkout.payment(rc, deviceKey(ctx), id(ctx), paymentId(ctx)));
    });
    routes.post(one + "/payments/{paymentId}/cancel", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(checkout.cancelPayment(rc, deviceKey(ctx), id(ctx), paymentId(ctx)));
    });
    routes.post(one + "/payments/{paymentId}/void", ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(checkout.voidPayment(rc, deviceKey(ctx), id(ctx), paymentId(ctx)));
    });
    routes.post(one + "/complete", ctx -> {
      RequestContext rc = require(ctx);
      reply(ctx, checkout.complete(rc, deviceKey(ctx), id(ctx), body(ctx), ctx.header(IdempotencyKey.HEADER)));
    });
    routes.get(CATALOG_PATH, ctx -> ctx.json(catalog.page(require(ctx), ctx.queryParam("cursor"))));
  }

  private RequestContext require(Context ctx) {
    RequestContext rc = RequestContexts.require(ctx);
    permissions.require(rc, PosService.SIGN_IN);
    return rc;
  }

  private static void reply(Context ctx, PosCheckoutService.Answer answer) {
    if (answer.replayed()) {
      ctx.header(PosDrawerController.REPLAYED_HEADER, "true");
    }
    ctx.json(answer.body());
  }

  /** The {paymentId} of the path: 404 NOT_FOUND unless a positive id. */
  private static long paymentId(Context ctx) {
    String raw = ctx.pathParam("paymentId");
    try {
      long id = Long.parseLong(raw);
      if (id > 0) {
        return id;
      }
    } catch (NumberFormatException e) {
      // below
    }
    throw new ResourceNotFoundException("NOT_FOUND", "Payment " + raw + " not found");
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
