package com.lesconstructionssapete.stempyerpserver.modules.pos;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.ETags;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

import io.javalin.http.Context;

/**
 * What a till reads to work (docs/ARCHITECTURE.md §33.15 step 9g), with a
 * POS session's token and its workstation's X-Device-Key, on pos.sale.make:
 *
 * <pre>
 * GET /pos/till-setup                     the till's setup, with an ETag (304 on If-None-Match)
 * GET /pos/customers  ?search=&amp;limit=     -> {data: [{id, customerNo, name, phone, city}]}
 * POST /pos/availability {productIds}     -> {workDate, siteId, data}: stock here and elsewhere (step 9i)
 * </pre>
 */
public class PosTillSetupController {

  public static final String SETUP_PATH = "/pos/till-setup";
  public static final String CUSTOMERS_PATH = "/pos/customers";
  public static final String AVAILABILITY_PATH = "/pos/availability";
  static final int DEFAULT_LIMIT = 20;
  static final int MAX_LIMIT = 50;

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();

  private final PosTillSetupService service;
  private final PosAvailabilityService stock;
  private final PermissionChecker permissions;

  public PosTillSetupController(PosTillSetupService service, PosAvailabilityService stock,
      PermissionChecker permissions) {
    this.service = service;
    this.stock = stock;
    this.permissions = permissions;
  }

  public void register(Routes routes) {
    routes.get(SETUP_PATH, ctx -> {
      RequestContext rc = require(ctx);
      ETags.json(ctx, JSON.writeValueAsBytes(service.setup(rc, DeviceKeys.fromRequest(ctx).orElse(null))));
    });
    routes.get(CUSTOMERS_PATH, ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(service.customers(rc, RequestParams.optionalString(ctx, "search"),
          RequestParams.integer(ctx, "limit", DEFAULT_LIMIT, 1, MAX_LIMIT)));
    });
    routes.post(AVAILABILITY_PATH, ctx -> {
      RequestContext rc = require(ctx);
      ctx.json(stock.availability(rc, DeviceKeys.fromRequest(ctx).orElse(null),
          ctx.body().isBlank() ? null : JsonBodies.read(ctx, PosAvailabilityService.Request.class)));
    });
  }

  private RequestContext require(Context ctx) {
    RequestContext rc = RequestContexts.require(ctx);
    permissions.require(rc, PosService.SIGN_IN);
    return rc;
  }
}
