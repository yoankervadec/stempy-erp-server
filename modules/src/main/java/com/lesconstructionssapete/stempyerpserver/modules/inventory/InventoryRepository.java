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

/** What the inventory module reads beyond the generic routes. Raw JDBC, no rules. */
public class InventoryRepository {

  /** Where a live location of the company is, and whether it is enabled. */
  public record LocationRef(long id, long siteId, boolean isEnabled) {
  }

  public Optional<LocationRef> location(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT id, site_id, is_enabled FROM locations
        WHERE id = ? AND company_id = ? AND deleted_at IS NULL""",
        rs -> new LocationRef(rs.getLong("id"), rs.getLong("site_id"), rs.getBoolean("is_enabled")),
        id, companyId);
  }

  /** The company's live locations among these ids, by id; an unknown one is absent. */
  public Map<Long, InventoryApi.LocationInfo> locationsById(UnitOfWork uow, long companyId,
      Collection<Long> locationIds) {
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(locationIds);
    Map<Long, InventoryApi.LocationInfo> out = new HashMap<>();
    Jdbc.queryList(uow, """
        SELECT id, code, site_id, purpose, is_sellable, is_enabled FROM locations
        WHERE company_id = ? AND deleted_at IS NULL AND id IN (""" + String.join(", ",
        Collections.nCopies(locationIds.size(), "?")) + ")",
        rs -> new InventoryApi.LocationInfo(rs.getLong("id"), rs.getString("code"), rs.getLong("site_id"),
            rs.getString("purpose"), rs.getBoolean("is_sellable"), rs.getBoolean("is_enabled")),
        params.toArray()).forEach(l -> out.put(l.id(), l));
    return out;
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
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM product_sites WHERE product_id = ? AND site_id = ? AND company_id = ? AND deleted_at IS NULL""",
        rs -> true, productId, siteId, companyId).isPresent();
  }

  /** The product's live TRANSFER rows: the site each of its sites is replenished from, by site. */
  public Map<Long, Long> transferSources(UnitOfWork uow, long companyId, long productId) {
    Map<Long, Long> out = new HashMap<>();
    for (long[] row : Jdbc.queryList(uow, """
        SELECT site_id, replenished_from_site_id FROM product_sites
        WHERE product_id = ? AND company_id = ? AND deleted_at IS NULL AND replenishment = 'TRANSFER'""",
        rs -> new long[] { rs.getLong("site_id"), rs.getLong("replenished_from_site_id") }, productId, companyId)) {
      out.put(row[0], row[1]);
    }
    return out;
  }

  /** Whether a live site of the company names this location as its default. */
  public boolean isDefaultLocation(UnitOfWork uow, long companyId, long locationId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM sites WHERE default_location_id = ? AND company_id = ? AND deleted_at IS NULL LIMIT 1""",
        rs -> true, locationId, companyId).isPresent();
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
    return Jdbc.queryList(uow, """
        SELECT id, code, is_enabled FROM sites WHERE company_id = ? AND deleted_at IS NULL ORDER BY code""",
        rs -> new SiteRow(rs.getLong("id"), rs.getString("code"), rs.getBoolean("is_enabled")), companyId);
  }

  /** The company's live sites among these ids, as InventoryApi gives them. */
  public Map<Long, InventoryApi.SiteInfo> sitesById(UnitOfWork uow, long companyId, Collection<Long> siteIds) {
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(siteIds);
    Map<Long, InventoryApi.SiteInfo> out = new HashMap<>();
    Jdbc.queryList(uow, "SELECT id, code, name, kind, is_enabled, default_location_id, province_code, country_code FROM sites WHERE company_id = ? AND deleted_at IS NULL"
        + " AND id IN (" + String.join(", ", Collections.nCopies(siteIds.size(), "?")) + ")",
        rs -> new InventoryApi.SiteInfo(rs.getLong("id"), rs.getString("code"), rs.getString("name"),
            rs.getString("kind"),
            SiteKind.STORE.name().equals(rs.getString("kind")), rs.getBoolean("is_enabled"),
            rs.getObject("default_location_id", Long.class), rs.getString("province_code"),
            rs.getString("country_code")),
        params.toArray()).forEach(s -> out.put(s.id(), s));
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
    List<Object> params = new ArrayList<>();
    params.add(companyId);
    params.addAll(productIds);
    return Jdbc.queryList(uow, """
        SELECT product_id, site_id, replenishment, replenished_from_site_id, lead_time_days, expected_restock_date
        FROM product_sites
        WHERE company_id = ? AND deleted_at IS NULL AND is_enabled
          AND product_id IN (""" + marks(productIds.size()) + ")",
        rs -> new ProductSiteRow(rs.getLong("product_id"), rs.getLong("site_id"),
            Replenishment.valueOf(rs.getString("replenishment")),
            rs.getObject("replenished_from_site_id", Long.class), rs.getObject("lead_time_days", Integer.class),
            rs.getObject("expected_restock_date", LocalDate.class)),
        params.toArray());
  }

  private static String marks(int n) {
    return String.join(", ", Collections.nCopies(n, "?"));
  }
}
