package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;

/** What the inventory module reads beyond the generic routes. Raw JDBC, no rules. */
public class InventoryRepository {

  /** Where a live location of the company is, and whether it is enabled. */
  public record LocationRef(long id, long siteId, boolean isEnabled) {
  }

  public Optional<LocationRef> location(UnitOfWork uow, long companyId, long id) {
    return Select.from(Location.DEF).where(Location.DEF.id().eq(id)).first(uow, companyId)
        .map(l -> new LocationRef(l.id(), l.siteId(), l.isEnabled()));
  }

  /** The company's live locations among these ids, by id; an unknown one is absent. */
  public Map<Long, InventoryApi.LocationInfo> locationsById(UnitOfWork uow, long companyId,
      Collection<Long> locationIds) {
    Map<Long, InventoryApi.LocationInfo> out = new HashMap<>();
    for (Location l : Select.from(Location.DEF).where(Location.DEF.id().in(locationIds)).list(uow, companyId)) {
      out.put(l.id(), new InventoryApi.LocationInfo(l.id(), l.code(), l.siteId(), l.purpose().name(),
          l.isSellable(), l.isEnabled()));
    }
    return out;
  }

  /** The site's enabled, sellable live locations, by code. */
  public List<InventoryApi.SellableLocation> sellableLocations(UnitOfWork uow, long companyId, long siteId) {
    return Select.from(Location.DEF).where(Location.SITE_ID.eq(siteId)).where(Location.IS_SELLABLE.eq(true))
        .where(Location.IS_ENABLED.eq(true)).orderBy(Location.CODE).list(uow, companyId).stream()
        .map(l -> new InventoryApi.SellableLocation(l.id(), l.code(), l.name())).toList();
  }

  /**
   * Whether something live still points at the site: one of its locations, or
   * a product's replenishment at it or from it.
   */
  public boolean siteInUse(UnitOfWork uow, long companyId, long siteId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM locations WHERE site_id = ? AND company_id = ? AND deleted_at IS NULL
        UNION ALL
        SELECT 1 FROM product_sites WHERE (site_id = ? OR replenished_from_site_id = ?) AND company_id = ?
          AND deleted_at IS NULL
        LIMIT 1""",
        rs -> true, siteId, companyId, siteId, siteId, companyId).isPresent();
  }

  /** Whether the product already has a live row at the site. */
  public boolean productSiteExists(UnitOfWork uow, long companyId, long productId, long siteId) {
    return Select.from(ProductSite.DEF)
        .where(ProductSite.PRODUCT_ID.eq(productId))
        .where(ProductSite.SITE_ID.eq(siteId))
        .exists(uow, companyId);
  }

  /** The product's live TRANSFER rows: the site each of its sites is replenished from, by site. */
  public Map<Long, Long> transferSources(UnitOfWork uow, long companyId, long productId) {
    Map<Long, Long> out = new HashMap<>();
    for (ProductSite ps : Select.from(ProductSite.DEF)
        .where(ProductSite.PRODUCT_ID.eq(productId))
        .where(ProductSite.REPLENISHMENT.eq(Replenishment.TRANSFER))
        .list(uow, companyId)) {
      // as before, a TRANSFER row without a source site reads as 0
      Long from = ps.replenishedFromSiteId();
      out.put(ps.siteId(), from == null ? 0L : from);
    }
    return out;
  }

  /** Whether a live site of the company names this location as its default. */
  public boolean isDefaultLocation(UnitOfWork uow, long companyId, long locationId) {
    return Select.from(Site.DEF).where(Site.DEFAULT_LOCATION_ID.eq(locationId)).exists(uow, companyId);
  }

  // ---- availability (§30.5, §30.6) ----

  /** A live site of the company. */
  public record SiteRow(long id, String code, boolean isEnabled) {
  }

  /** A product's stock at a site: the sums over its enabled sellable live locations. */
  public record SiteStock(long productId, long siteId, BigDecimal onHand, BigDecimal reserved) {
  }

  /** A live product site: how the product is replenished at the site. */
  public record ProductSiteRow(long productId, long siteId, Replenishment replenishment, Long fromSiteId,
      Integer leadTimeDays, LocalDate expectedRestockDate) {
  }

  /** The company's live sites, by code. */
  public List<SiteRow> sites(UnitOfWork uow, long companyId) {
    return Select.from(Site.DEF).orderBy(Site.CODE).list(uow, companyId).stream()
        .map(s -> new SiteRow(s.id(), s.code(), s.isEnabled())).toList();
  }

  /** The company's live sites among these ids, as InventoryApi gives them. */
  public Map<Long, InventoryApi.SiteInfo> sitesById(UnitOfWork uow, long companyId, Collection<Long> siteIds) {
    Map<Long, InventoryApi.SiteInfo> out = new HashMap<>();
    for (Site s : Select.from(Site.DEF).where(Site.DEF.id().in(siteIds)).list(uow, companyId)) {
      out.put(s.id(), new InventoryApi.SiteInfo(s.id(), s.code(), s.name(), s.kind().name(), s.kind() == SiteKind.STORE,
          s.isEnabled(), s.defaultLocationId(), s.provinceCode(), s.countryCode()));
    }
    return out;
  }

  /** What each product has at each site that holds a balance of it; a site with none is absent. */
  public List<SiteStock> siteStock(UnitOfWork uow, long companyId, Collection<Long> productIds) {
    if (productIds.isEmpty()) {
      return List.of();
    }
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(productIds);
    return Jdbc.queryList(uow, """
        SELECT b.product_id, l.site_id, SUM(b.on_hand) AS on_hand, SUM(b.reserved) AS reserved
        FROM inventory_balances b JOIN locations l ON l.id = b.location_id
        WHERE b.company_id = ? AND l.is_sellable AND l.is_enabled AND l.deleted_at IS NULL
          AND b.product_id IN (""" + marks(productIds.size()) + """
        )
        GROUP BY b.product_id, l.site_id""",
        rs -> new SiteStock(rs.getLong("product_id"), rs.getLong("site_id"), rs.getBigDecimal("on_hand"),
            rs.getBigDecimal("reserved")),
        params.toArray());
  }

  /** The products' live product sites. */
  public List<ProductSiteRow> productSites(UnitOfWork uow, long companyId, Collection<Long> productIds) {
    if (productIds.isEmpty()) {
      return List.of();
    }
    return Select.from(ProductSite.DEF)
        .where(ProductSite.IS_ENABLED.eq(true))
        .where(ProductSite.PRODUCT_ID.in(productIds))
        .list(uow, companyId).stream()
        .map(ps -> new ProductSiteRow(ps.productId(), ps.siteId(), ps.replenishment(), ps.replenishedFromSiteId(),
            ps.leadTimeDays() == null ? null : ps.leadTimeDays().intValue(), ps.expectedRestockDate()))
        .toList();
  }

  private static String marks(int n) {
    return String.join(", ", Collections.nCopies(n, "?"));
  }
}
