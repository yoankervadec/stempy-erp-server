package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * roles and role_permissions, each company's own (docs/ARCHITECTURE.md §16.2):
 * every query takes the company. Raw JDBC, no rules. Deleted roles (none are
 * made today) are never found.
 */
public class RoleRepository {

  public record StoredRole(long id, int version, RoleFields fields) {
  }

  /** A role as a membership lists it. */
  public record RoleRef(long id, String code, String name, boolean isEnabled) {
  }

  public Optional<StoredRole> find(UnitOfWork uow, long companyId, long id) {
    return Select.from(Role.DEF).where(Role.DEF.id().eq(id)).first(uow, companyId).map(RoleRepository::stored);
  }

  public Optional<StoredRole> findForUpdate(UnitOfWork uow, long companyId, long id) {
    return Select.from(Role.DEF).where(Role.DEF.id().eq(id)).forUpdate().first(uow, companyId)
        .map(RoleRepository::stored);
  }

  /** Among the company's live roles: the unique key ends with live_key. */
  public boolean codeTaken(UnitOfWork uow, long companyId, String code) {
    return Select.from(Role.DEF).where(Role.CODE.eq(code)).exists(uow, companyId);
  }

  /** The company's live roles with these codes, by code. */
  public List<RoleRef> findByCodes(UnitOfWork uow, long companyId, Collection<String> codes) {
    if (codes.isEmpty()) {
      return List.of();
    }
    return Select.from(Role.DEF).where(Role.CODE.in(codes)).orderBy(Role.CODE).list(uow, companyId).stream()
        .map(r -> new RoleRef(r.id(), r.code(), r.name(), Boolean.TRUE.equals(r.isEnabled()))).toList();
  }

  public long insert(UnitOfWork uow, long companyId, RoleFields f, long userId, Instant now) {
    return Insert.into(Role.DEF)
        .set(Role.CODE, f.code())
        .set(Role.NAME, f.name())
        .set(Role.DESCRIPTION, f.description())
        .set(Role.ALL_PERMISSIONS, f.allPermissions())
        .set(Role.IS_ENABLED, f.isEnabled())
        .run(uow, new WriteContext(companyId, userId, now));
  }

  /** Replaces the editable columns and bumps the version if the row is still at {@code version}. */
  public int update(UnitOfWork uow, long companyId, long id, int version, RoleFields f, long userId, Instant now) {
    return Update.of(Role.DEF)
        .set(Role.NAME, f.name())
        .set(Role.DESCRIPTION, f.description())
        .set(Role.ALL_PERMISSIONS, f.allPermissions())
        .set(Role.IS_ENABLED, f.isEnabled())
        .where(Role.DEF.id().eq(id))
        .where(Role.DEF.versionField().eq((long) version))
        .run(uow, new WriteContext(companyId, userId, now));
  }

  /** Stored names, sorted; may include names the code no longer declares. */
  public Set<String> permissions(UnitOfWork uow, long companyId, long roleId) {
    return new TreeSet<>(Jdbc.queryList(uow,
        "SELECT permission FROM role_permissions WHERE company_id = ? AND role_id = ?",
        rs -> rs.getString("permission"), companyId, roleId));
  }

  public void replacePermissions(UnitOfWork uow, long companyId, long roleId, Set<String> permissions,
      long actingUserId, Instant now) {
    Jdbc.update(uow, "DELETE FROM role_permissions WHERE company_id = ? AND role_id = ?", companyId, roleId);
    for (String p : permissions) {
      Jdbc.update(uow, """
          INSERT INTO role_permissions (role_id, company_id, permission, created_at, created_by)
          VALUES (?, ?, ?, ?, ?)""",
          roleId, companyId, p, now, actingUserId);
    }
  }

  private static StoredRole stored(Role r) {
    return new StoredRole(r.id(), r.version().intValue(), new RoleFields(r.code(), r.name(), r.description(),
        Boolean.TRUE.equals(r.allPermissions()), Boolean.TRUE.equals(r.isEnabled())));
  }

  static RoleRef ref(ResultSet rs) throws SQLException {
    return new RoleRef(rs.getLong("id"), rs.getString("code"), rs.getString("name"), rs.getBoolean("is_enabled"));
  }
}
