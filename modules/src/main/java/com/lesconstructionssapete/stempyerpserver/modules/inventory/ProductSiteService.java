package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindTransferSourcesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.ProductSiteExistsOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The product sites' RecordRules (docs/ARCHITECTURE.md §30.13):
 * <ul>
 * <li>only an INVENTORY product has one, and at most one live row per site;</li>
 * <li>a TRANSFER names the site it comes from, never the site itself, and
 * never closes a loop (A from B, B from A); a PURCHASE names none.</li>
 * </ul>
 */
public class ProductSiteService implements RecordRules {

  private final ItemsApi items;
  private final ProductSiteExistsOperation exists;
  private final FindTransferSourcesOperation transferSources;

  ProductSiteService(ItemsApi items, ProductSiteExistsOperation exists,
      FindTransferSourcesOperation transferSources) {
    this.items = items;
    this.exists = exists;
    this.transferSources = transferSources;
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    if (!(record.get(ProductSite.PRODUCT_ID.name()) instanceof Number product)
        || !(record.get(ProductSite.SITE_ID.name()) instanceof Number site)) {
      return; // REQUIRED, from the fields' own checks
    }
    long productId = product.longValue();
    long siteId = site.longValue();
    long companyId = rc.companyId();

    ProductInfo info = items.products(uow, companyId, List.of(productId)).get(productId);
    if (info != null && !info.isInventory()) {
      v.add(ProductSite.PRODUCT_ID.name(), "NOT_AN_INVENTORY_PRODUCT", "only an inventory product has stock",
          Validation.params("type", info.type()));
    }
    if (record.get(ProductSite.DEF.id().name()) == null
        && exists.execute(uow, new ProductSiteExistsOperation.Input(companyId, productId, siteId))) {
      v.add(ProductSite.SITE_ID.name(), "PRODUCT_SITE_EXISTS", "the product already has a row at this site");
    }

    String fromField = ProductSite.REPLENISHED_FROM_SITE_ID.name();
    Object from = record.get(fromField);
    boolean transfer = Replenishment.TRANSFER.name()
        .equals(String.valueOf(record.get(ProductSite.REPLENISHMENT.name())));
    if (!transfer) {
      if (from != null) {
        v.add(fromField, "NOT_A_TRANSFER", "only a transfer comes from another site");
      }
      return;
    }
    if (!(from instanceof Number fromSite)) {
      v.add(fromField, "REQUIRED", "a transfer comes from another site");
    } else if (fromSite.longValue() == siteId) {
      v.add(fromField, "SAME_SITE", "a site can't be replenished from itself");
    } else if (ReplenishmentChain.loops(
        transferSources.execute(uow, new FindTransferSourcesOperation.Input(companyId, productId)),
        siteId, fromSite.longValue())) {
      v.add(fromField, "REPLENISHMENT_CYCLE", "the sites would replenish each other in a loop");
    }
  }
}
