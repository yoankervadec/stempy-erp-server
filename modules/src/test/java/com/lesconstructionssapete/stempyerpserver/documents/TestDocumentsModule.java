package com.lesconstructionssapete.stempyerpserver.documents;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Test-only: the test order as a document at /test/orders, and plain prices
 * at /test/prices (their tables come from the test's seed).
 */
public final class TestDocumentsModule implements ERPModule {

  public static final String PATH = "/test/orders";
  public static final String PRICES = "/test/prices";

  /** Offered while the order is a draft; its texts are in i18n/test.documents.yaml (test resources). */
  static final ResourceAction POST = ResourceAction.onRecord("post").post("/post")
      .permission("test.order.update").confirm()
      .when(row -> "DRAFT".equals(String.valueOf(row.get("status"))));

  @Override
  public String name() {
    return "test.documents";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions.declareEntity("test.order", "test orders");
    permissions.declareEntity("test.price", "test prices");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(TestOrder.class, TestOrderLine.class, TestPayment.class, TestPrice.class);
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry services) {
    services.get(DocumentEndpoints.class).register(routes, PATH, Document.of(TestOrder.DEF)
        .collection(TestOrder.LINES_REL)
        .collection(TestOrder.PAYMENTS_REL)
        .rules(new TestOrderService()), "test.order");
    EntityEndpoints entities = services.get(EntityEndpoints.class);
    entities.register(routes, PRICES, TestPrice.DEF, "test.price");

    // a record action on the document's header, like a sales invoice's "post"
    entities.action(TestOrder.DEF, POST);
    UnitOfWorkFactory uows = services.get(UnitOfWorkFactory.class);
    routes.post(PATH + "/{id}/post", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = Long.parseLong(ctx.pathParam("id"));
      int changed = uows.execute(uow -> Jdbc.update(uow,
          "UPDATE test_orders SET status = 'POSTED', version = version + 1 WHERE id = ? AND company_id = ?"
              + " AND status = 'DRAFT' AND deleted_at IS NULL", id, rc.companyId()));
      ctx.status(changed == 1 ? 204 : 409);
    });
  }
}
