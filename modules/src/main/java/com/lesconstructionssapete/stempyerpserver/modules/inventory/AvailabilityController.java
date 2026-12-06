package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Availability;
import com.lesconstructionssapete.stempyerpserver.platform.error.BadRequestException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

import io.javalin.http.Context;

/**
 * HTTP for availability (docs/API_GUIDE.md, "Inventory: availability"),
 * inventory.availability.read:
 *
 * <pre>
 * GET /inventory/availability?productIds=12,15[&amp;siteId=2][&amp;quantity=3]
 *   -&gt; {"workDate": "2026-12-05", "data": [{productId, productNo, siteId, siteCode, quantity, onHand,
 *        reserved, available, incoming, isAvailable, eta: {date, source, fromSiteId, fromSiteCode} | null}]}
 * </pre>
 *
 * One row per product and site: the site asked, else every enabled site.
 * {@code quantity} (default 1) is asked of each product; a cart with a
 * quantity per line goes through InventoryApi.availability.
 */
public class AvailabilityController {

  public static final String PATH = "/inventory/availability";

  private final AvailabilityService service;

  public AvailabilityController(AvailabilityService service) {
    this.service = service;
  }

  public void register(Routes routes) {
    routes.get(PATH, ctx -> {
      Availability a = service.read(RequestContexts.require(ctx), productIds(ctx), longParam(ctx, "siteId"),
          quantity(ctx));
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("workDate", a.workDate());
      body.put("data", a.rows());
      ctx.json(body);
    });
  }

  /** Comma-separated, the parameter possibly repeated: productIds=1,2&amp;productIds=3. */
  private static List<Long> productIds(Context ctx) {
    List<Long> ids = new ArrayList<>();
    for (String raw : ctx.queryParams("productIds")) {
      for (String part : raw.split(",")) {
        if (part.isBlank()) {
          continue;
        }
        try {
          ids.add(Long.parseLong(part.strip()));
        } catch (NumberFormatException e) {
          throw invalid("productIds", "must be product ids separated by commas, such as 12,15");
        }
      }
    }
    return ids;
  }

  private static Long longParam(Context ctx, String name) {
    String raw = ctx.queryParam(name);
    if (raw == null || raw.isBlank()) {
      return null;
    }
    try {
      return Long.parseLong(raw.strip());
    } catch (NumberFormatException e) {
      throw invalid(name, "must be a whole number");
    }
  }

  private static BigDecimal quantity(Context ctx) {
    String raw = ctx.queryParam("quantity");
    if (raw == null || raw.isBlank()) {
      return BigDecimal.ONE;
    }
    try {
      return new BigDecimal(raw.strip());
    } catch (NumberFormatException e) {
      throw invalid("quantity", "must be a number such as 2 or 1.5");
    }
  }

  private static BadRequestException invalid(String name, String message) {
    return new BadRequestException("INVALID_PARAMETER", name + " " + message);
  }
}
