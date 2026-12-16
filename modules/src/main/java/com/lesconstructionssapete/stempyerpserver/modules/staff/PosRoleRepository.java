package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** pos_roles and their permission rows (docs/ARCHITECTURE.md §37.2). No rules: PosRoleService has them. */
public class PosRoleRepository {

  public record StoredPosRole(long id, int version, PosRoleFields fields) {
  }

  private static final String COLUMNS = "id, version, code, name, all_permissions, max_line_discount_percent,"
      + " max_document_discount_percent, may_override_price, max_price_override_percent, may_sell_below_cost,"
      + " is_enabled";

  public Optional<StoredPosRole> find(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, "SELECT " + COLUMNS + " FROM pos_roles WHERE company_id = ? AND id = ?"
        + " AND deleted_at IS NULL", PosRoleRepository::stored, companyId, id);
  }

  public Optional<StoredPosRole> findForUpdate(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, "SELECT " + COLUMNS + " FROM pos_roles WHERE company_id = ? AND id = ?"
        + " AND deleted_at IS NULL FOR UPDATE", PosRoleRepository::stored, companyId, id);
  }

  /** Among the company's live POS roles: the unique key ends with live_key. */
  public boolean codeTaken(UnitOfWork uow, long companyId, String code) {
    return Jdbc.queryFirst(uow, "SELECT 1 FROM pos_roles WHERE company_id = ? AND code = ? AND live_key IS NOT NULL",
        rs -> true, companyId, code).isPresent();
  }

  public long insert(UnitOfWork uow, long companyId, PosRoleFields f, long userId, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO pos_roles (company_id, version, code, name, all_permissions, max_line_discount_percent,
          max_document_discount_percent, may_override_price, max_price_override_percent, may_sell_below_cost,
          is_enabled, created_at, created_by, updated_at, updated_by, live_key)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)""",
        companyId, f.code(), f.name(), f.allPermissions(), f.maxLineDiscountPercent(),
        f.maxDocumentDiscountPercent(), f.mayOverridePrice(), f.maxPriceOverridePercent(), f.maySellBelowCost(),
        f.isEnabled(), now, userId, now, userId);
  }

  /** Replaces the editable columns and bumps the version if the row is still at {@code version}. */
  public int update(UnitOfWork uow, long companyId, long id, int version, PosRoleFields f, long userId,
      Instant now) {
    return Jdbc.update(uow, """
        UPDATE pos_roles
        SET name = ?, all_permissions = ?, max_line_discount_percent = ?, max_document_discount_percent = ?,
          may_override_price = ?, max_price_override_percent = ?, may_sell_below_cost = ?, is_enabled = ?,
          version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND version = ? AND deleted_at IS NULL""",
        f.name(), f.allPermissions(), f.maxLineDiscountPercent(), f.maxDocumentDiscountPercent(),
        f.mayOverridePrice(), f.maxPriceOverridePercent(), f.maySellBelowCost(), f.isEnabled(), now, userId,
        companyId, id, version);
  }

  /** Stored names, sorted; may include names the code no longer declares. */
  public Set<String> permissions(UnitOfWork uow, long companyId, long posRoleId) {
    return new TreeSet<>(Jdbc.queryList(uow,
        "SELECT permission FROM pos_role_permissions WHERE company_id = ? AND pos_role_id = ?",
        rs -> rs.getString("permission"), companyId, posRoleId));
  }

  public void replacePermissions(UnitOfWork uow, long companyId, long posRoleId, Set<String> permissions,
      long actingUserId, Instant now) {
    Jdbc.update(uow, "DELETE FROM pos_role_permissions WHERE company_id = ? AND pos_role_id = ?", companyId,
        posRoleId);
    for (String p : permissions) {
      Jdbc.update(uow, """
          INSERT INTO pos_role_permissions (pos_role_id, company_id, permission, created_at, created_by)
          VALUES (?, ?, ?, ?, ?)""",
          posRoleId, companyId, p, now, actingUserId);
    }
  }

  private static StoredPosRole stored(ResultSet rs) throws SQLException {
    return new StoredPosRole(rs.getLong("id"), rs.getInt("version"), new PosRoleFields(rs.getString("code"),
        rs.getString("name"), rs.getBoolean("all_permissions"), rs.getBigDecimal("max_line_discount_percent"),
        rs.getBigDecimal("max_document_discount_percent"), rs.getBoolean("may_override_price"),
        rs.getBigDecimal("max_price_override_percent"), rs.getBoolean("may_sell_below_cost"),
        rs.getBoolean("is_enabled")));
  }
}
