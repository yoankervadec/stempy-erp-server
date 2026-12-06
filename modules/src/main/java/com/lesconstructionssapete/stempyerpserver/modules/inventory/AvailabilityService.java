package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Ask;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Availability;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.AvailabilityRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Eta;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteAvailability;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository.ProductSiteRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository.SiteRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryRepository.SiteStock;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LoadAvailabilityOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Availability and the ETA (orchestrator), docs/ARCHITECTURE.md §30.5 and
 * §30.6: per product and site, on hand, reserved, available, incoming, and
 * when the quantity asked isn't available, the date it can be there.
 * Published through InventoryApi (no permission), and served at
 * GET /inventory/availability (inventory.availability.read).
 */
public class AvailabilityService {

  public static final String READ = "inventory.availability.read";
  /** The most products one request asks about. */
  static final int MAX_PRODUCTS = 200;

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final ItemsApi items;
  private final LoadAvailabilityOperation load;

  public AvailabilityService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, ItemsApi items,
      LoadAvailabilityOperation load) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.items = items;
    this.load = load;
  }

  /**
   * The route's form: the same quantity for every product. Errors name the
   * query's parameters: productIds, productIds[i], quantity, siteId.
   */
  public Availability read(RequestContext rc, List<Long> productIds, Long siteId, BigDecimal quantity) {
    permissions.require(rc, READ);
    AvailabilityRequest request = AvailabilityRequest.at(siteId);
    for (long id : productIds) {
      request = request.product(id, quantity);
    }
    AvailabilityRequest asked = request;
    return uowFactory.executeReadOnly(uow -> answer(uow, rc, asked, true));
  }

  /** InventoryApi.availability: errors as products[i].productId, products[i].quantity. */
  public Availability availability(UnitOfWork uow, RequestContext rc, AvailabilityRequest request) {
    return answer(uow, rc, request, false);
  }

  private Availability answer(UnitOfWork uow, RequestContext rc, AvailabilityRequest request, boolean query) {
    long companyId = rc.companyId();
    List<Ask> asks = request.products();
    String list = query ? "productIds" : "products";
    var v = Validation.check();
    if (asks.isEmpty()) {
      v.add(list, "REQUIRED", "at least one product");
    } else if (asks.size() > MAX_PRODUCTS) {
      v.add(list, "TOO_MANY", "at most " + MAX_PRODUCTS + " products", Validation.params("max", MAX_PRODUCTS));
    }
    if (query) {
      // one quantity for all: checked once
      checkQuantity(v, "quantity", asks.isEmpty() ? BigDecimal.ONE : asks.get(0).quantity());
    } else {
      for (int i = 0; i < asks.size(); i++) {
        checkQuantity(v, "products[" + i + "].quantity", asks.get(i).quantity());
      }
    }
    v.throwIfInvalid();

    Set<Long> ids = new LinkedHashSet<>();
    asks.forEach(a -> ids.add(a.productId()));
    Map<Long, ProductInfo> products = items.products(uow, companyId, ids);
    Set<Long> seen = new HashSet<>();
    for (int i = 0; i < asks.size(); i++) {
      long id = asks.get(i).productId();
      String field = query ? "productIds[" + i + "]" : "products[" + i + "].productId";
      ProductInfo product = products.get(id);
      if (!seen.add(id)) {
        v.add(field, "DUPLICATE_PRODUCT", "product " + id + " is asked twice");
      } else if (product == null) {
        v.add(field, "NOT_FOUND", "no product " + id);
      } else if (!product.isInventory()) {
        v.add(field, "NOT_AN_INVENTORY_PRODUCT", product.productNo() + " isn't stocked",
            Validation.params("type", product.type()));
      }
    }
    var data = load.execute(uow, new LoadAvailabilityOperation.Input(companyId, ids));
    Map<Long, SiteRow> sites = new HashMap<>();
    data.sites().forEach(s -> sites.put(s.id(), s));
    if (request.siteId() != null && !sites.containsKey(request.siteId())) {
      v.add("siteId", "NOT_FOUND", "no site " + request.siteId());
    }
    v.throwIfInvalid();

    List<SiteRow> shown = request.siteId() != null ? List.of(sites.get(request.siteId()))
        : data.sites().stream().filter(SiteRow::isEnabled).toList();
    Map<Long, Map<Long, SiteStock>> stock = new HashMap<>();
    data.stock().forEach(s -> stock.computeIfAbsent(s.productId(), k -> new HashMap<>()).put(s.siteId(), s));
    Map<Long, Map<Long, EtaPlanner.Rule>> rules = new HashMap<>();
    for (ProductSiteRow r : data.productSites()) {
      rules.computeIfAbsent(r.productId(), k -> new HashMap<>()).put(r.siteId(), new EtaPlanner.Rule(
          Replenishment.valueOf(r.replenishment()), r.fromSiteId(), r.leadTimeDays(), r.expectedRestockDate()));
    }

    LocalDate workDate = rc.workDate();
    List<SiteAvailability> rows = new ArrayList<>();
    for (Ask ask : asks) {
      ProductInfo product = products.get(ask.productId());
      Map<Long, SiteStock> atSites = stock.getOrDefault(ask.productId(), Map.of());
      Map<Long, BigDecimal> available = new HashMap<>();
      atSites.forEach((site, s) -> available.put(site, s.onHand().subtract(s.reserved())));
      BigDecimal quantity = plain(ask.quantity());
      for (SiteRow site : shown) {
        SiteStock s = atSites.get(site.id());
        BigDecimal onHand = s == null ? BigDecimal.ZERO : plain(s.onHand());
        BigDecimal reserved = s == null ? BigDecimal.ZERO : plain(s.reserved());
        BigDecimal free = plain(onHand.subtract(reserved));
        boolean enough = free.compareTo(quantity) >= 0;
        Eta eta = enough ? null
            : EtaPlanner.of(site.id(), quantity, workDate, available,
                rules.getOrDefault(ask.productId(), Map.of()))
                .map(a -> new Eta(a.date(), a.source(), a.fromSiteId(),
                    a.fromSiteId() == null ? null : code(sites, a.fromSiteId())))
                .orElse(null);
        rows.add(new SiteAvailability(product.id(), product.productNo(), site.id(), site.code(), quantity, onHand,
            reserved, free, BigDecimal.ZERO, enough, eta));
      }
    }
    return new Availability(workDate, rows);
  }

  private static void checkQuantity(Validation v, String field, BigDecimal q) {
    if (q == null) {
      v.add(field, "REQUIRED", "required");
    } else if (q.signum() <= 0) {
      v.add(field, "MUST_BE_POSITIVE", "a quantity above zero");
    } else {
      v.maxScale(field, q, 4);
      v.max(field, q, InventoryPostingService.MAX_QUANTITY);
    }
  }

  private static String code(Map<Long, SiteRow> sites, long id) {
    SiteRow site = sites.get(id);
    return site == null ? null : site.code();
  }

  /** 5 rather than 5.0000. */
  private static BigDecimal plain(BigDecimal q) {
    return q.signum() == 0 ? BigDecimal.ZERO : q.stripTrailingZeros();
  }
}
