package com.lesconstructionssapete.stempyerpserver.modules.inventory;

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

  /** Whether the site has a live location. */
  public boolean siteHasLocations(UnitOfWork uow, long companyId, long siteId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM locations WHERE site_id = ? AND company_id = ? AND deleted_at IS NULL LIMIT 1""",
        rs -> true, siteId, companyId).isPresent();
  }

  /** Whether a live site of the company names this location as its default. */
  public boolean isDefaultLocation(UnitOfWork uow, long companyId, long locationId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM sites WHERE default_location_id = ? AND company_id = ? AND deleted_at IS NULL LIMIT 1""",
        rs -> true, locationId, companyId).isPresent();
  }
}
