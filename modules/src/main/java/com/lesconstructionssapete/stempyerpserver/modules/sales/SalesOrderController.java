package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * A sales order's own routes beyond the document's (docs/ARCHITECTURE.md
 * §30.5, §33.8): GET /sales/orders/{id}/reservations, what each inventory
 * line holds; POST /sales/orders/{id}/post, an invoice of whole lines;
 * POST /sales/orders/{id}/close, done with lines left (§35.9).
 */
final class SalesOrderController {

  /** Offered on an open order to holders of sales.salesOrder.post. */
  static final ResourceAction POST = ResourceAction.onRecord("post").post("/post")
      .permission(SalesOrderService.POST_PERMISSION).confirm()
      .when(SalesOrderService::open);
  /** Offered on an open order to holders of sales.salesOrder.close. */
  static final ResourceAction CLOSE = ResourceAction.onRecord("close").post("/close")
      .permission(SalesOrderService.CLOSE_PERMISSION).confirm()
      .when(SalesOrderService::open);

  private final SalesOrderService orders;
  private final EntityEndpoints entities;
  private final DocumentEndpoints documents;
  private final Document document;
  private final Document posted;

  SalesOrderController(SalesOrderService orders, EntityEndpoints entities, DocumentEndpoints documents,
      Document document, Document posted) {
    this.posted = posted;
    this.orders = orders;
    this.entities = entities;
    this.documents = documents;
    this.document = document;
  }

  void register(Routes routes) {
    routes.get(SalesModule.ORDERS_PATH + "/{id}/reservations", ctx -> ctx.json(Map.of("lines",
        orders.reservations(RequestContexts.require(ctx), RequestParams.id(ctx, "Sales order")))));

    entities.action(SalesOrder.DEF, POST);
    routes.post(SalesModule.ORDERS_PATH + "/{id}" + POST.suffix(), ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "Sales order");
      JsonNode body = ctx.body().isBlank() ? null : JsonBodies.read(ctx, JsonNode.class);
      SalesOrderService.Posted done;
      try {
        done = orders.post(rc, id, body);
      } catch (ConflictException e) {
        if (e.current() == null && "VERSION_CONFLICT".equals(e.code())) {
          throw e.withCurrent(documents.read(rc, document, id));
        }
        throw e;
      }
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("invoiceId", done.invoiceId());
      out.put("invoiceNo", done.invoiceNo());
      out.put("total", done.total());
      out.put("lineIds", done.lineIds());
      out.put("done", done.done());
      out.put("order", documents.read(rc, done.done() ? posted : document, id));
      ctx.json(out);
    });

    entities.action(SalesOrder.DEF, CLOSE);
    routes.post(SalesModule.ORDERS_PATH + "/{id}" + CLOSE.suffix(), ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "Sales order");
      JsonNode body = ctx.body().isBlank() ? null : JsonBodies.read(ctx, JsonNode.class);
      try {
        orders.close(rc, id, body);
      } catch (ConflictException e) {
        if (e.current() == null && "VERSION_CONFLICT".equals(e.code())) {
          throw e.withCurrent(documents.read(rc, document, id));
        }
        throw e;
      }
      ctx.json(documents.read(rc, this.posted, id));
    });
  }
}
