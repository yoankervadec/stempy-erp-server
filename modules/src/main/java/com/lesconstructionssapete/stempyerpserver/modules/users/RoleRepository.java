package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** roles and role_permissions. Raw JDBC, no rules. Deleted roles (none are made today) are never found. */
public class RoleRepository {

  public record StoredRole(long id, int version, RoleFields fields) {
  }

  /** A role as a membership lists it. */
  public record RoleRef(long id, String code, String name, boolean isEnabled) {
  }

  private static final String COLUMNS = "id, version, code, name, description, all_permissions, is_enabled";

  public Optional<StoredRole> find(UnitOfWork uow, long id) {
    return Jdbc.queryFirst(uow, "SELECT " + COLUMNS + " FROM roles WHERE id = ? AND deleted_at IS NULL",
        RoleRepository::stored, id);
  }

  public Optional<StoredRole> findForUpdate(UnitOfWork uow, long id) {
    return Jdbc.queryFirst(uow, "SELECT " + COLUMNS + " FROM roles WHERE id = ? AND deleted_at IS NULL FOR UPDATE",
        RoleRepository::stored, id);
  }

  /** Codes are unique across deleted roles too (one UNIQUE key). */
  public boolean codeTaken(UnitOfWork uow, String code) {
    return Jdbc.queryFirst(uow, "SELECT 1 FROM roles WHERE code = ?", rs -> true, code).isPresent();
  }

  /** The live roles with these codes, by code. */
  public List<RoleRef> findByCodes(UnitOfWork uow, Collection<String> codes) {
    if (codes.isEmpty()) {
      return List.of();
    }
    return Jdbc.queryList(uow, "SELECT id, code, name, is_enabled FROM roles WHERE deleted_at IS NULL AND code IN ("
        + String.join(", ", Collections.nCopies(codes.size(), "?")) + ") ORDER BY code",
        RoleRepository::ref, codes.toArray());
  }

  public long insert(UnitOfWork uow, RoleFields f, long userId, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO roles (version, code, name, description, all_permissions, is_enabled, created_at, created_by,
          updated_at, updated_by, live_key)
        VALUES (0, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)""",
        f.code(), f.name(), f.description(), f.allPermissions(), f.isEnabled(), now, userId, now, userId);
  }

  /** Replaces the editable columns and bumps the version if the row is still at {@code version}. */
  public int update(UnitOfWork uow, long id, int version, RoleFields f, long userId, Instant now) {
    return Jdbc.update(uow, """
        UPDATE roles
        SET name = ?, description = ?, all_permissions = ?, is_enabled = ?, version = version + 1,
            updated_at = ?, updated_by = ?
        WHERE id = ? AND version = ? AND deleted_at IS NULL""",
        f.name(), f.description(), f.allPermissions(), f.isEnabled(), now, userId, id, version);
  }

  /** Stored names, sorted; may include names the code no longer declares. */
  public Set<String> permissions(UnitOfWork uow, long roleId) {
    return new TreeSet<>(Jdbc.queryList(uow, "SELECT permission FROM role_permissions WHERE role_id = ?",
        rs -> rs.getString("permission"), roleId));
  }

  public void replacePermissions(UnitOfWork uow, long roleId, Set<String> permissions, long actingUserId,
      Instant now) {
    Jdbc.update(uow, "DELETE FROM role_permissions WHERE role_id = ?", roleId);
    for (String p : permissions) {
      Jdbc.update(uow, "INSERT INTO role_permissions (role_id, permission, created_at, created_by) VALUES (?, ?, ?, ?)",
          roleId, p, now, actingUserId);
    }
  }

  /** Every company in which someone holds this role, enabled membership or not. */
  public Set<Long> companiesUsing(UnitOfWork uow, long roleId) {
    return new TreeSet<>(Jdbc.queryList(uow, "SELECT DISTINCT company_id FROM user_company_roles WHERE role_id = ?",
        rs -> rs.getLong("company_id"), roleId));
  }

  private static StoredRole stored(ResultSet rs) throws SQLException {
    return new StoredRole(rs.getLong("id"), rs.getInt("version"), new RoleFields(rs.getString("code"),
        rs.getString("name"), rs.getString("description"), rs.getBoolean("all_permissions"),
        rs.getBoolean("is_enabled")));
  }

  static RoleRef ref(ResultSet rs) throws SQLException {
    return new RoleRef(rs.getLong("id"), rs.getString("code"), rs.getString("name"), rs.getBoolean("is_enabled"));
  }
}
