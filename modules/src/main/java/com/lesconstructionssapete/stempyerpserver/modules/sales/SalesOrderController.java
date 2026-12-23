package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * What each inventory line of a sales order holds (docs/ARCHITECTURE.md
 * §30.5, §33.8): GET /sales/orders/{id}/reservations.
 */
final class SalesOrderController {

  private final SalesOrderService orders;

  SalesOrderController(SalesOrderService orders) {
    this.orders = orders;
  }

  void register(Routes routes) {
    routes.get(SalesModule.ORDERS_PATH + "/{id}/reservations", ctx -> ctx.json(Map.of("lines",
        orders.reservations(RequestContexts.require(ctx), RequestParams.id(ctx, "Sales order")))));
  }
}
