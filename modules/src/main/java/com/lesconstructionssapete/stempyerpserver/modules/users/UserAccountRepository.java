package com.lesconstructionssapete.stempyerpserver.modules.users;

import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi.RoleGrant;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.UserProfile;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.UserDirectory.UserSummary;

/** users + user_credentials, for authentication. Raw JDBC, no rules. */
public class UserAccountRepository {

  /**
   * What login needs to decide. {@code active} folds every "may log in" flag:
   * user enabled and not deleted, credential enabled, and at least one company
   * the user may work in (enabled membership in an enabled company).
   */
  public record LoginCandidate(UserProfile user, long credentialId, String passwordHash, boolean active) {
  }

  public record UserRef(long id) {
  }

  /** A user's current password: the latest credential that isn't deleted. */
  public record Credential(long id, String passwordHash, boolean isEnabled) {
  }

  /** A live user account as an administrator changes it. */
  public record StoredUser(long id, int version, UserFields fields) {
  }

  /** The user's own language and the company's default, as stored (codes or null). */
  public record Languages(String user, String company) {
  }

  /** A user's own time zone (null: none chosen) and a company's (§23.15 C13). */
  public record TimeZoneIds(String user, String company) {
  }

  /** Latest non-deleted credential of the user with this user number. */
  public Optional<LoginCandidate> findLoginCandidate(UnitOfWork uow, String userNo) {
    return Jdbc.queryFirst(uow, """
        SELECT u.id, u.user_no, u.name, u.language, u.time_zone, cr.id AS credential_id, cr.password_hash,
               (u.is_enabled AND u.deleted_at IS NULL AND cr.is_enabled AND EXISTS (
                  SELECT 1 FROM user_companies uc JOIN companies c ON c.id = uc.company_id
                  WHERE uc.user_id = u.id AND uc.is_enabled AND c.is_enabled)) AS active
        FROM users u
        JOIN user_credentials cr ON cr.user_id = u.id AND cr.deleted_at IS NULL
        WHERE u.user_no = ?
        ORDER BY cr.id DESC
        LIMIT 1""",
        rs -> new LoginCandidate(profile(rs), rs.getLong("credential_id"), rs.getString("password_hash"),
            rs.getBoolean("active")),
        userNo);
  }

  public Optional<UserProfile> findProfile(UnitOfWork uow, long userId) {
    return Jdbc.queryFirst(uow, "SELECT id, user_no, name, language, time_zone FROM users WHERE id = ? AND deleted_at IS NULL",
        UserAccountRepository::profile, userId);
  }

  public Optional<UserRef> findByUserNo(UnitOfWork uow, String userNo) {
    return Jdbc.queryFirst(uow, "SELECT id FROM users WHERE user_no = ? AND deleted_at IS NULL",
        rs -> new UserRef(rs.getLong("id")), userNo);
  }

  /** Id, user number and name of these users, deleted ones included; at most 1000 ids at a time. */
  public List<UserSummary> findSummaries(UnitOfWork uow, Collection<Long> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    return Jdbc.queryList(uow, "SELECT id, user_no, name FROM users WHERE id IN ("
        + String.join(", ", Collections.nCopies(ids.size(), "?")) + ")",
        rs -> new UserSummary(rs.getLong("id"), rs.getString("user_no"), rs.getString("name")), ids.toArray());
  }

  /** The user with this user number, deleted or not (user numbers are unique across both). */
  public Optional<UserRef> findAnyByUserNo(UnitOfWork uow, String userNo) {
    return Jdbc.queryFirst(uow, "SELECT id FROM users WHERE user_no = ?", rs -> new UserRef(rs.getLong("id")), userNo);
  }

  /**
   * A live user's own language and, when {@code companyId} isn't null, that
   * company's default. Empty if the user (or the company) doesn't exist.
   */
  public Optional<Languages> findLanguages(UnitOfWork uow, long userId, Long companyId) {
    if (companyId == null) {
      return Jdbc.queryFirst(uow, "SELECT language FROM users WHERE id = ? AND deleted_at IS NULL",
          rs -> new Languages(rs.getString("language"), null), userId);
    }
    return Jdbc.queryFirst(uow, """
        SELECT u.language, c.default_language
        FROM users u JOIN companies c ON c.id = ?
        WHERE u.id = ? AND u.deleted_at IS NULL""",
        rs -> new Languages(rs.getString("language"), rs.getString("default_language")), companyId, userId);
  }

  /**
   * A live user's own language, locking the row: empty if there is no such
   * user, an empty inner Optional if they chose none.
   */
  public Optional<Optional<String>> findLanguageForUpdate(UnitOfWork uow, long userId) {
    return Jdbc.queryFirst(uow, "SELECT language FROM users WHERE id = ? AND deleted_at IS NULL FOR UPDATE",
        rs -> Optional.ofNullable(rs.getString("language")), userId);
  }

  /** The user is their own updater: only they change their language. */
  public void setLanguage(UnitOfWork uow, long userId, String language, Instant now) {
    Jdbc.update(uow, "UPDATE users SET language = ?, updated_at = ?, updated_by = id WHERE id = ?",
        language, now, userId);
  }

  /** The user's own time zone and the company's; empty if the user or the company doesn't exist. */
  public Optional<TimeZoneIds> findTimeZones(UnitOfWork uow, long userId, long companyId) {
    return Jdbc.queryFirst(uow, """
        SELECT u.time_zone, c.time_zone AS company_time_zone
        FROM users u JOIN companies c ON c.id = ?
        WHERE u.id = ? AND u.deleted_at IS NULL""",
        rs -> new TimeZoneIds(rs.getString("time_zone"), rs.getString("company_time_zone")), companyId, userId);
  }

  /** As findLanguageForUpdate, for the user's own time zone. */
  public Optional<Optional<String>> findTimeZoneForUpdate(UnitOfWork uow, long userId) {
    return Jdbc.queryFirst(uow, "SELECT time_zone FROM users WHERE id = ? AND deleted_at IS NULL FOR UPDATE",
        rs -> Optional.ofNullable(rs.getString("time_zone")), userId);
  }

  /** The user is their own updater: only they change their time zone. */
  public void setTimeZone(UnitOfWork uow, long userId, String timeZone, Instant now) {
    Jdbc.update(uow, "UPDATE users SET time_zone = ?, updated_at = ?, updated_by = id WHERE id = ?",
        timeZone, now, userId);
  }

  /** The current credential of a live, enabled user. */
  public Optional<Credential> findCredential(UnitOfWork uow, long userId) {
    return Jdbc.queryFirst(uow, CREDENTIAL_SQL, UserAccountRepository::credential, userId);
  }

  /** As findCredential, locking the credential row. */
  public Optional<Credential> findCredentialForUpdate(UnitOfWork uow, long userId) {
    return Jdbc.queryFirst(uow, CREDENTIAL_SQL + " FOR UPDATE", UserAccountRepository::credential, userId);
  }

  private static final String CREDENTIAL_SQL = """
      SELECT cr.id, cr.password_hash, cr.is_enabled
      FROM user_credentials cr JOIN users u ON u.id = cr.user_id AND u.is_enabled AND u.deleted_at IS NULL
      WHERE cr.user_id = ? AND cr.deleted_at IS NULL
      ORDER BY cr.id DESC
      LIMIT 1""";

  private static Credential credential(ResultSet rs) throws SQLException {
    return new Credential(rs.getLong("id"), rs.getString("password_hash"), rs.getBoolean("is_enabled"));
  }

  /**
   * Soft-deletes the current credential(s) and inserts the new one (keeps history).
   *
   * @param actingUserId who set it: the user, an administrator, or SYSTEM (the set-password command)
   */
  public void replacePassword(UnitOfWork uow, UserRef user, String passwordHash, long actingUserId, Instant now) {
    Jdbc.update(uow, """
        UPDATE user_credentials SET deleted_at = ?, live_key = NULL WHERE user_id = ? AND deleted_at IS NULL""",
        now, user.id());
    Jdbc.update(uow, """
        INSERT INTO user_credentials (company_id, user_id, password_hash, is_enabled, created_at, created_by,
          live_key)
        VALUES (?, ?, ?, TRUE, ?, ?, 1)""", SystemActor.COMPANY_ID, user.id(), passwordHash, now, actingUserId);
  }

  private static UserProfile profile(ResultSet rs) throws SQLException {
    return new UserProfile(rs.getLong("id"), rs.getString("user_no"), rs.getString("name"),
        rs.getString("language"), rs.getString("time_zone"));
  }

  // ---- account administration ----

  public Optional<StoredUser> findAccount(UnitOfWork uow, long id) {
    return Jdbc.queryFirst(uow, "SELECT id, version, user_no, name, is_enabled FROM users"
        + " WHERE id = ? AND deleted_at IS NULL", UserAccountRepository::stored, id);
  }

  public Optional<StoredUser> findAccountForUpdate(UnitOfWork uow, long id) {
    return Jdbc.queryFirst(uow, "SELECT id, version, user_no, name, is_enabled FROM users"
        + " WHERE id = ? AND deleted_at IS NULL FOR UPDATE", UserAccountRepository::stored, id);
  }

  public long insertUser(UnitOfWork uow, UserFields f, long actingUserId, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO users (company_id, version, user_no, name, is_enabled, created_at, created_by, updated_at,
          updated_by, live_key)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, 1)""",
        SystemActor.COMPANY_ID, f.userNo(), f.name(), f.isEnabled(), now, actingUserId, now, actingUserId);
  }

  /** Name and enabled flag, if the row is still at {@code version}; bumps it. Returns the rows changed. */
  public int updateUser(UnitOfWork uow, long id, int version, UserFields f, long actingUserId, Instant now) {
    return Jdbc.update(uow, """
        UPDATE users SET name = ?, is_enabled = ?, version = version + 1, updated_at = ?, updated_by = ?
        WHERE id = ? AND version = ? AND deleted_at IS NULL""",
        f.name(), f.isEnabled(), now, actingUserId, id, version);
  }

  private static StoredUser stored(ResultSet rs) throws SQLException {
    return new StoredUser(rs.getLong("id"), rs.getInt("version"),
        new UserFields(rs.getString("user_no"), rs.getString("name"), rs.getBoolean("is_enabled")));
  }

  // ---- PINs and approvers (§32.7) ----

  /**
   * Who may approve in a company: {@code active} folds the user enabled and
   * not deleted, an enabled membership of the company and the company
   * enabled. {@code pinHash} null: no PIN set.
   */
  public record ApproverCandidate(long id, String userNo, String name, String pinHash, boolean active) {
    @Override
    public String toString() {
      return "ApproverCandidate[id=" + id + ", userNo=" + userNo + "]";
    }
  }

  /** Sets (or, with null, clears) a user's PIN. Not a change of the account: no version bump. */
  public int setPin(UnitOfWork uow, long userId, String pinHash, Instant now) {
    return Jdbc.update(uow, "UPDATE users SET pin_hash = ?, pin_set_at = ? WHERE id = ? AND deleted_at IS NULL",
        pinHash, pinHash == null ? null : now, userId);
  }

  /**
   * Replaces a credential's hash with a stronger one of the same password
   * (PasswordHasher.needsRehash). Not a new password, so the row stays the
   * same credential, set by the same person. False when the hash changed
   * meanwhile: a new password wins.
   */
  public boolean upgradePasswordHash(UnitOfWork uow, long credentialId, String oldHash, String newHash) {
    return Jdbc.update(uow, """
        UPDATE user_credentials SET password_hash = ?
         WHERE id = ? AND password_hash = ? AND deleted_at IS NULL""", newHash, credentialId, oldHash) == 1;
  }

  /** The same for a PIN: pin_set_at doesn't move, the PIN is the same. */
  public boolean upgradePinHash(UnitOfWork uow, long userId, String oldHash, String newHash) {
    return Jdbc.update(uow, "UPDATE users SET pin_hash = ? WHERE id = ? AND pin_hash = ? AND deleted_at IS NULL",
        newHash, userId, oldHash) == 1;
  }

  public Optional<ApproverCandidate> findApprover(UnitOfWork uow, String userNo, long companyId) {
    return Jdbc.queryFirst(uow, """
        SELECT u.id, u.user_no, u.name, u.pin_hash,
               (u.is_enabled AND u.deleted_at IS NULL AND EXISTS (
                  SELECT 1 FROM user_companies uc JOIN companies c ON c.id = uc.company_id
                  WHERE uc.user_id = u.id AND uc.company_id = ? AND uc.is_enabled AND c.is_enabled)) AS active
        FROM users u
        WHERE u.user_no = ? AND u.deleted_at IS NULL""",
        rs -> new ApproverCandidate(rs.getLong("id"), rs.getString("user_no"), rs.getString("name"),
            rs.getString("pin_hash"), rs.getBoolean("active")),
        companyId, userNo);
  }

  /** The user's enabled roles in the company, through an enabled membership. */
  public List<RoleGrant> findRoleGrants(UnitOfWork uow, long userId, long companyId) {
    return Jdbc.queryList(uow, """
        SELECT r.id, r.all_permissions
        FROM user_company_roles ucr
        JOIN user_companies uc ON uc.user_id = ucr.user_id AND uc.company_id = ucr.company_id AND uc.is_enabled
        JOIN roles r ON r.company_id = ucr.company_id AND r.id = ucr.role_id AND r.is_enabled
          AND r.deleted_at IS NULL
        WHERE ucr.user_id = ? AND ucr.company_id = ?
        ORDER BY r.id""",
        rs -> new RoleGrant(rs.getLong("id"), rs.getBoolean("all_permissions")), userId, companyId);
  }
}
