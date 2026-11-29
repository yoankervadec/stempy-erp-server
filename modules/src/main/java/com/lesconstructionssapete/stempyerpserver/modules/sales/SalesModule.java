package com.lesconstructionssapete.stempyerpserver.modules.sales;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindSetupIdOperation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Sales (docs/ARCHITECTURE.md §28): so far the posting setup, at
 * /sales/setup, a document whose lines are the revenue accounts per product
 * category. After gl in AllModules (it names GL accounts and uses
 * GeneralLedgerApi) and masterdata.items (product categories).
 */
public class SalesModule implements ERPModule {

  static final String SETUP = "sales.setup";
  public static final String SETUP_PATH = "/sales/setup";

  private final SalesRepository repository = new SalesRepository();

  @Override
  public String name() {
    return "sales";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions.declareEntity(SETUP, "the sales posting setup");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(SalesSetup.class, SalesCategoryAccount.class);
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    serviceRegistry.get(DocumentEndpoints.class).register(routes, SETUP_PATH, Document.of(SalesSetup.DEF)
        .collection(SalesSetup.CATEGORY_ACCOUNTS_REL)
        .rules(new SalesSetupService(serviceRegistry.get(GeneralLedgerApi.class),
            new FindSetupIdOperation(repository))), SETUP);
    serviceRegistry.get(EntityEndpoints.class).layout(SalesSetup.DEF, RecordLayout.of(SalesSetup.DEF)
        .section("accounts", 2, SalesSetup.RECEIVABLES_ACCOUNT_ID, SalesSetup.REVENUE_ACCOUNT_ID)
        .section("taxes", 2, SalesSetup.GST_ACCOUNT_ID, SalesSetup.HST_ACCOUNT_ID, SalesSetup.QST_ACCOUNT_ID,
            SalesSetup.PST_ACCOUNT_ID)
        .collection(SalesSetup.CATEGORY_ACCOUNTS_REL, c -> c
            .columns(SalesCategoryAccount.PRODUCT_CATEGORY_ID, SalesCategoryAccount.REVENUE_ACCOUNT_ID).editable())
        .tab(RecordLayout.HISTORY));
  }
}
