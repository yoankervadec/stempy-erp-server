package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository.RoleRef;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.CompanySummary;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * Memberships (user_companies), role assignments and permission overrides:
 * who may work in which company, with what. Raw JDBC, no rules.
 *
 * "Accessible" always means: an enabled membership in an enabled company.
 */
public class AccessRepository {

  public record CompanyRow(CompanySummary company, boolean isDefault) {
  }

  /** What roles give a user in one company. */
  public record RoleGrants(boolean allPermissions, Set<String> permissions) {
  }

  public record Overrides(Set<String> granted, Set<String> denied) {
  }

  /** A user's membership of one company, with what an administrator lists about the user. */
  public record MemberRow(long userId, String userNo, String name, boolean userEnabled, boolean isEnabled) {
  }

  /** The companies the user may work in, by code. */
  public List<CompanyRow> accessibleCompanies(UnitOfWork uow, long userId) {
    return Jdbc.queryList(uow, """
        SELECT c.id, c.code, c.description, (u.default_company_id <=> c.id) AS is_default
        FROM user_companies uc
        JOIN companies c ON c.id = uc.company_id
        JOIN users u ON u.id = uc.user_id
        WHERE uc.user_id = ? AND uc.is_enabled AND c.is_enabled
        ORDER BY c.code""",
        rs -> new CompanyRow(new CompanySummary(rs.getLong("id"), rs.getString("code"), rs.getString("description"),
            rs.getLong("id") == SystemActor.COMPANY_ID), rs.getBoolean("is_default")),
        userId);
  }

  public boolean canAccess(UnitOfWork uow, long userId, long companyId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM user_companies uc JOIN companies c ON c.id = uc.company_id
        WHERE uc.user_id = ? AND uc.company_id = ? AND uc.is_enabled AND c.is_enabled""",
        rs -> true, userId, companyId).isPresent();
  }

  /** Union over the user's enabled, non-deleted roles in this company. */
  public RoleGrants roleGrants(UnitOfWork uow, long userId, long companyId) {
    boolean[] all = { false };
    Set<String> permissions = new HashSet<>();
    Jdbc.queryList(uow, """
        SELECT r.all_permissions, rp.permission
        FROM user_company_roles ucr
        JOIN roles r ON r.company_id = ucr.company_id AND r.id = ucr.role_id AND r.is_enabled
          AND r.deleted_at IS NULL
        LEFT JOIN role_permissions rp ON rp.company_id = r.company_id AND rp.role_id = r.id
        WHERE ucr.user_id = ? AND ucr.company_id = ?""",
        rs -> {
          all[0] |= rs.getBoolean("all_permissions");
          String p = rs.getString("permission");
          if (p != null) {
            permissions.add(p);
          }
          return null;
        },
        userId, companyId);
    return new RoleGrants(all[0], permissions);
  }

  public Overrides overrides(UnitOfWork uow, long userId, long companyId) {
    Set<String> granted = new HashSet<>();
    Set<String> denied = new HashSet<>();
    Jdbc.queryList(uow, "SELECT permission, effect FROM user_permission_overrides WHERE user_id = ? AND company_id = ?",
        rs -> (OverrideEffect.valueOf(rs.getString("effect")) == OverrideEffect.DENY ? denied : granted)
            .add(rs.getString("permission")),
        userId, companyId);
    return new Overrides(granted, denied);
  }

  // ---- administration ----

  public Optional<Long> findCompanyIdByCode(UnitOfWork uow, String code) {
    return Jdbc.queryFirst(uow, "SELECT id FROM companies WHERE code = ?", rs -> rs.getLong("id"), code);
  }

  /** The company's live role with this code. */
  public Optional<Long> findRoleIdByCode(UnitOfWork uow, long companyId, String code) {
    return Jdbc.queryFirst(uow, "SELECT id FROM roles WHERE company_id = ? AND code = ? AND deleted_at IS NULL",
        rs -> rs.getLong("id"), companyId, code);
  }

  /** Those of these ids that name a company, enabled or not. */
  public Set<Long> existingCompanies(UnitOfWork uow, Set<Long> ids) {
    if (ids.isEmpty()) {
      return Set.of();
    }
    return new TreeSet<>(Jdbc.queryList(uow, "SELECT id FROM companies WHERE id IN ("
        + String.join(", ", Collections.nCopies(ids.size(), "?")) + ")", rs -> rs.getLong("id"), ids.toArray()));
  }

  /** Empty: no membership; else whether it is enabled. */
  public Optional<Boolean> membership(UnitOfWork uow, long userId, long companyId) {
    return Jdbc.queryFirst(uow, "SELECT is_enabled FROM user_companies WHERE user_id = ? AND company_id = ?",
        rs -> rs.getBoolean("is_enabled"), userId, companyId);
  }

  public boolean hasRole(UnitOfWork uow, long userId, long companyId, long roleId) {
    return Jdbc.queryFirst(uow, "SELECT 1 FROM user_company_roles WHERE user_id = ? AND company_id = ? AND role_id = ?",
        rs -> true, userId, companyId, roleId).isPresent();
  }

  /** Adds the membership, or re-enables it if it was disabled. */
  public void grantMembership(UnitOfWork uow, long userId, long companyId, long actingUserId, Instant now) {
    Jdbc.update(uow, """
        INSERT INTO user_companies (user_id, company_id, is_enabled, created_at, created_by)
        VALUES (?, ?, TRUE, ?, ?)
        ON DUPLICATE KEY UPDATE is_enabled = TRUE""",
        userId, companyId, now, actingUserId);
  }

  /** Only when the user has no default yet, and never the SYSTEM company: it is no working company (§16.7). */
  public void setDefaultCompanyIfMissing(UnitOfWork uow, long userId, long companyId) {
    if (companyId == SystemActor.COMPANY_ID) {
      return;
    }
    Jdbc.update(uow, "UPDATE users SET default_company_id = ? WHERE id = ? AND default_company_id IS NULL",
        companyId, userId);
  }

  /** Idempotent. */
  public void assignRole(UnitOfWork uow, long userId, long companyId, long roleId, long actingUserId, Instant now) {
    Jdbc.update(uow, """
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at, created_by)
        VALUES (?, ?, ?, ?, ?)
        ON DUPLICATE KEY UPDATE role_id = role_id""",
        userId, companyId, roleId, now, actingUserId);
  }

  // ---- access administration ----

  /**
   * Locks every company row: access changes run one at a time, so two
   * concurrent changes can't each see the other's manager still in place and
   * together leave a company with none. Call it first in the transaction (its
   * reads then see what the previous change committed).
   */
  public void lockCompanies(UnitOfWork uow) {
    Jdbc.queryList(uow, "SELECT id FROM companies ORDER BY id FOR UPDATE", rs -> rs.getLong("id"));
  }

  /** The company's memberships (enabled or not) of live users, by user number. */
  public List<MemberRow> members(UnitOfWork uow, long companyId) {
    return Jdbc.queryList(uow, """
        SELECT u.id, u.user_no, u.name, u.is_enabled AS user_enabled, uc.is_enabled
        FROM user_companies uc JOIN users u ON u.id = uc.user_id AND u.deleted_at IS NULL
        WHERE uc.company_id = ?
        ORDER BY u.user_no""",
        AccessRepository::member, companyId);
  }

  public Optional<MemberRow> member(UnitOfWork uow, long companyId, long userId) {
    return Jdbc.queryFirst(uow, """
        SELECT u.id, u.user_no, u.name, u.is_enabled AS user_enabled, uc.is_enabled
        FROM user_companies uc JOIN users u ON u.id = uc.user_id AND u.deleted_at IS NULL
        WHERE uc.company_id = ? AND uc.user_id = ?""",
        AccessRepository::member, companyId, userId);
  }

  /** Users who can work in the company now: enabled membership, enabled live user, enabled company. */
  public List<Long> activeMemberIds(UnitOfWork uow, long companyId) {
    return Jdbc.queryList(uow, """
        SELECT uc.user_id
        FROM user_companies uc
        JOIN users u ON u.id = uc.user_id AND u.is_enabled AND u.deleted_at IS NULL
        JOIN companies c ON c.id = uc.company_id AND c.is_enabled
        WHERE uc.company_id = ? AND uc.is_enabled
        ORDER BY uc.user_id""",
        rs -> rs.getLong("user_id"), companyId);
  }

  /** Every company the user is a member of, enabled membership or not. */
  public Set<Long> membershipCompanies(UnitOfWork uow, long userId) {
    return new TreeSet<>(Jdbc.queryList(uow, "SELECT company_id FROM user_companies WHERE user_id = ?",
        rs -> rs.getLong("company_id"), userId));
  }

  /** The user's roles in the company, disabled ones included, by code. */
  public List<RoleRef> roles(UnitOfWork uow, long userId, long companyId) {
    return Jdbc.queryList(uow, """
        SELECT r.id, r.code, r.name, r.is_enabled
        FROM user_company_roles ucr
        JOIN roles r ON r.company_id = ucr.company_id AND r.id = ucr.role_id AND r.deleted_at IS NULL
        WHERE ucr.user_id = ? AND ucr.company_id = ?
        ORDER BY r.code""",
        RoleRepository::ref, userId, companyId);
  }

  /** permission -> GRANT or DENY, by permission. */
  public Map<String, OverrideEffect> overrideEffects(UnitOfWork uow, long userId, long companyId) {
    Map<String, OverrideEffect> out = new TreeMap<>();
    Jdbc.queryList(uow, "SELECT permission, effect FROM user_permission_overrides WHERE user_id = ? AND company_id = ?",
        rs -> out.put(rs.getString("permission"), OverrideEffect.valueOf(rs.getString("effect"))), userId, companyId);
    return out;
  }

  public void setMembershipEnabled(UnitOfWork uow, long userId, long companyId, boolean enabled) {
    Jdbc.update(uow, "UPDATE user_companies SET is_enabled = ? WHERE user_id = ? AND company_id = ?",
        enabled, userId, companyId);
  }

  public void revokeRole(UnitOfWork uow, long userId, long companyId, long roleId) {
    Jdbc.update(uow, "DELETE FROM user_company_roles WHERE user_id = ? AND company_id = ? AND role_id = ?",
        userId, companyId, roleId);
  }

  /** Adds the override or changes its effect. */
  public void setOverride(UnitOfWork uow, long userId, long companyId, String permission, OverrideEffect effect,
      long actingUserId, Instant now) {
    Jdbc.update(uow, """
        INSERT INTO user_permission_overrides (user_id, company_id, permission, effect, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?)
        ON DUPLICATE KEY UPDATE effect = VALUES(effect), created_at = VALUES(created_at),
          created_by = VALUES(created_by)""",
        userId, companyId, permission, effect, now, actingUserId);
  }

  public void removeOverride(UnitOfWork uow, long userId, long companyId, String permission) {
    Jdbc.update(uow, "DELETE FROM user_permission_overrides WHERE user_id = ? AND company_id = ? AND permission = ?",
        userId, companyId, permission);
  }

  private static MemberRow member(ResultSet rs) throws SQLException {
    return new MemberRow(rs.getLong("id"), rs.getString("user_no"), rs.getString("name"),
        rs.getBoolean("user_enabled"), rs.getBoolean("is_enabled"));
  }
}
