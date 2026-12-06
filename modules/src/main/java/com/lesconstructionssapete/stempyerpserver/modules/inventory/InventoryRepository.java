package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.util.HashMap;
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
}
