package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.AvailabilityRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Eta;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteAvailability;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR of the stock a till shows beside its product list
 * (docs/ARCHITECTURE.md §33.15 step 9i): what the store and the company's
 * other sites have of some products, and when more is expected at the store.
 * On pos.sale.make alone, checked by the caller (PosTillSetupController).
 * Inventory's own answer (InventoryApi.availability), less what a cashier
 * has no use for. Nothing is locked or held: the cart checks again.
 */
public class PosAvailabilityService {

  /** The most products one request asks about: inventory's own limit. */
  static final int MAX_PRODUCTS = 200;

  private final UnitOfWorkFactory uowFactory;
  private final TillService tills;
  private final ItemsApi items;
  private final InventoryApi inventory;

  public PosAvailabilityService(UnitOfWorkFactory uowFactory, TillService tills, ItemsApi items,
      InventoryApi inventory) {
    this.uowFactory = uowFactory;
    this.tills = tills;
    this.items = items;
    this.inventory = inventory;
  }

  /** The body of POST /pos/availability. */
  public record Request(List<Long> productIds) {
  }

  /** @param siteId the store's site: what "here" is */
  public record Answer(LocalDate workDate, long siteId, List<ProductStock> data) {
  }

  /**
   * A stocked product, in its stock unit.
   *
   * @param available   at the store, on hand less reserved, never below zero
   * @param others      the company's other enabled sites, by code
   * @param nextReceipt when the store can have one more; null while it has
   *                    one, or when nothing says
   */
  public record ProductStock(long productId, BigDecimal available, List<SiteStock> others, Eta nextReceipt) {
  }

  /** @param isStore a store; else a warehouse */
  public record SiteStock(long siteId, String code, String name, boolean isStore, BigDecimal available) {
  }

  /**
   * The products in the order asked, each once. What has no stock to show is
   * left out rather than refused: a service, and a product deleted since the
   * till read the catalog. 422 productIds: REQUIRED, TOO_MANY.
   */
  public Answer availability(RequestContext rc, String deviceKey, Request request) {
    return uowFactory.executeReadOnly(uow -> {
      long here = tills.till(uow, rc, deviceKey, false).register().storeSiteId();
      Set<Long> ids = ids(request);
      Map<Long, ProductInfo> products = items.products(uow, rc.companyId(), ids);
      AvailabilityRequest ask = AvailabilityRequest.at(null);
      for (long id : ids) {
        ProductInfo p = products.get(id);
        if (p != null && p.isInventory()) {
          ask = ask.product(id, BigDecimal.ONE);
        }
      }
      if (ask.products().isEmpty()) {
        return new Answer(rc.workDate(), here, List.of());
      }
      var found = inventory.availability(uow, rc, ask);
      Map<Long, List<SiteAvailability>> byProduct = new LinkedHashMap<>();
      Set<Long> siteIds = new LinkedHashSet<>();
      for (SiteAvailability row : found.rows()) {
        byProduct.computeIfAbsent(row.productId(), k -> new ArrayList<>()).add(row);
        siteIds.add(row.siteId());
      }
      Map<Long, SiteInfo> sites = inventory.sites(uow, rc.companyId(), siteIds);
      List<ProductStock> data = new ArrayList<>();
      byProduct.forEach((productId, rows) -> data.add(stock(productId, rows, here, sites)));
      return new Answer(found.workDate(), here, data);
    });
  }

  private static ProductStock stock(long productId, List<SiteAvailability> rows, long here,
      Map<Long, SiteInfo> sites) {
    BigDecimal available = BigDecimal.ZERO;
    Eta nextReceipt = null;
    List<SiteStock> others = new ArrayList<>();
    for (SiteAvailability row : rows) {
      BigDecimal free = row.available().max(BigDecimal.ZERO);
      if (row.siteId() == here) {
        available = free;
        nextReceipt = row.eta();
      } else {
        SiteInfo site = sites.get(row.siteId());
        others.add(new SiteStock(site.id(), site.code(), site.name(), site.isStore(), free));
      }
    }
    return new ProductStock(productId, available, others, nextReceipt);
  }

  private static Set<Long> ids(Request request) {
    List<Long> asked = request == null || request.productIds() == null ? List.of() : request.productIds();
    if (asked.isEmpty()) {
      throw ValidationFailedException.field("productIds", "REQUIRED", "at least one product");
    }
    if (asked.size() > MAX_PRODUCTS) {
      throw ValidationFailedException.field("productIds", "TOO_MANY", "at most " + MAX_PRODUCTS + " products",
          Map.of("max", MAX_PRODUCTS));
    }
    int missing = asked.indexOf(null);
    if (missing >= 0) {
      throw ValidationFailedException.field("productIds[" + missing + "]", "REQUIRED", "a product's id");
    }
    return new LinkedHashSet<>(asked);
  }
}
