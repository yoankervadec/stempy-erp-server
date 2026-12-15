package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.DeleteProductBarcodesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindBarcodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindBarcodeOwnerOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindBaseCurrencyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindByCodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.LoadCatalogChangesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.KeepOnePrimaryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindCategoryProductsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindProductsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.SetCurrentPriceOperation;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Master data: products and product categories. Plain records with no
 * business rules beyond their field declarations, so the generic
 * EntityEndpoints serve them entirely:
 *
 * <pre>
 * QUERY /masterdata/products            GET / PATCH / DELETE /masterdata/products/{id}            POST
 * QUERY /masterdata/product-categories  GET / PATCH / DELETE /masterdata/product-categories/{id}  POST
 * QUERY /masterdata/product-barcodes    GET / PATCH / DELETE /masterdata/product-barcodes/{id}    POST
 * GET   /masterdata/products/lookup?code=...   (a scanned or typed code's product)
 * </pre>
 *
 * Barcodes (docs/ARCHITECTURE.md §32.8) have rules of their own
 * (ProductBarcodeService) and keep one primary per product
 * (PrimaryBarcodeService, on EntityChanged).
 *
 * Depends on the users module (created_by / updated_by relations), so it must
 * come after it in AllModules.
 */
public class ItemsModule implements ERPModule {

  /** Filled by later modules through ItemsApi, read by ProductService. */
  private final ProductUsage usage = new ProductUsage();
  private final ItemRepository repository = new ItemRepository();
  private final FindBarcodeOperation findBarcode = new FindBarcodeOperation(repository);
  private PrimaryBarcodeService primaryBarcodes; // built in registerServices, used by registerEventHandlers

  static final String BARCODE_PERMISSION = "masterdata.productBarcode";

  @Override
  public String name() {
    return "masterdata.items";
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions
        .declareEntity("masterdata.product", "products")
        .declareEntity("masterdata.productCategory", "product categories")
        .declareEntity(BARCODE_PERMISSION, "product barcodes")
        .declareFieldRead("masterdata.product", "cost",
            "See what products cost: their unit cost, and the costs and margins on price changes and inventory journals");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(Product.class, ProductCategory.class, ProductBarcode.class);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    AuditLog audit = serviceRegistry.get(AuditLog.class);
    serviceRegistry.register(ItemsApi.class, new ItemsApiService(new FindProductsOperation(repository),
        new FindCategoryProductsOperation(repository), new FindByCodeOperation(repository),
        new SetCurrentPriceOperation(repository, audit), usage, new LoadCatalogChangesOperation(repository)));
    primaryBarcodes = new PrimaryBarcodeService(new KeepOnePrimaryOperation(repository, audit), findBarcode,
        new DeleteProductBarcodesOperation(repository, audit));
  }

  @Override
  public void registerEventHandlers(EventBus eventBus, ServiceRegistry services) {
    // one primary barcode per product; a deleted product's barcodes go with it
    eventBus.subscribe(EntityChanged.class, EntityChanged.on(Product.DEF, primaryBarcodes::onProductChange));
    eventBus.subscribe(EntityChanged.class, EntityChanged.on(ProductBarcode.DEF, primaryBarcodes::onBarcodeChange));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    EntityEndpoints crud = serviceRegistry.get(EntityEndpoints.class);
    // before the products' {id} routes, which would take "lookup" for an id
    new ProductLookupController(new ProductLookupService(serviceRegistry.get(UnitOfWorkFactory.class),
        serviceRegistry.get(PermissionChecker.class), new FindByCodeOperation(repository),
        new FindProductsOperation(repository))).register(routes);
    crud.register(routes, "/masterdata/products", Product.DEF, "masterdata.product");
    crud.rules(Product.DEF, new ProductService(new FindBaseCurrencyOperation(repository),
        serviceRegistry.get(TaxApi.class), usage));
    crud.register(routes, "/masterdata/product-categories", ProductCategory.DEF, "masterdata.productCategory");
    crud.register(routes, "/masterdata/product-barcodes", ProductBarcode.DEF, BARCODE_PERMISSION);
    crud.rules(ProductBarcode.DEF, new ProductBarcodeService(new FindBarcodeOwnerOperation(repository),
        findBarcode));

    // Record layouts (docs/ARCHITECTURE.md §23.7)
    crud.layout(Product.DEF, RecordLayout.of(Product.DEF)
        .section("general", 2, Product.PRODUCT_NO, Product.NAME, Product.TYPE, Product.PRODUCT_CATEGORY_ID,
            Product.IS_ENABLED)
        .section("pricing", 2, Product.UNIT_AMOUNT, Product.CURRENCY_ID, Product.UNIT_OF_MEASURE_ID,
            Product.TAX_CATEGORY_CODE)
        .section("inventory", 2, Product.COSTING_METHOD, Product.UNIT_COST)
        .collection(Product.BARCODES_REL, c -> c
            .columns(ProductBarcode.BARCODE, ProductBarcode.QUANTITY, ProductBarcode.IS_PRIMARY)));
    crud.layout(ProductBarcode.DEF, RecordLayout.of(ProductBarcode.DEF)
        .section("general", 2, ProductBarcode.PRODUCT_ID, ProductBarcode.BARCODE, ProductBarcode.QUANTITY,
            ProductBarcode.IS_PRIMARY));
    crud.layout(ProductCategory.DEF, RecordLayout.of(ProductCategory.DEF)
        .section("general", 2, ProductCategory.CODE, ProductCategory.DESCRIPTION, ProductCategory.IS_ENABLED)
        .collection(ProductCategory.PRODUCTS_REL, c -> c
            .columns(Product.PRODUCT_NO, Product.NAME, Product.UNIT_AMOUNT, Product.IS_ENABLED)));
  }
}
