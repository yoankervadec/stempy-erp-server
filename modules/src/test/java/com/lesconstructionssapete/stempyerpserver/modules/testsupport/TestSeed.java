package com.lesconstructionssapete.stempyerpserver.modules.testsupport;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * The one place tests insert their companies, users, memberships, roles,
 * currencies and units (docs/FOUNDATION.md F6, F7). Each helper writes every
 * NOT NULL column: what the test gives, then the standard columns it left out
 * (version 0, created_at / updated_at now, created_by / updated_by SYSTEM,
 * is_enabled TRUE), then the table's defaults below. A schema change to these
 * tables is made here, not in every test.
 *
 * The SYSTEM user and the SYSTEM company hold id 1, so a test's own companies
 * and users start at 2. Currencies, units and tax data are each company's own
 * rows (F7): every company gets the Canadian tax data (CanadianTaxSeed) and
 * its own ADMINISTRATOR role (id administratorRoleId(company)), and its
 * currencies, units and other roles from currency(), unit() and role(). A
 * role is assigned in its own company only (F7b). Runs inside MySqlTestStack's seeder, with foreign key
 * checks off; live_key is set by the stack afterwards.
 *
 * <pre>
 * TestSeed seed = TestSeed.on(st);
 * seed.company(ACME, "ACME");
 * seed.user(U1, "U1", "Admin", ACME);
 * seed.member(U1, ACME);
 * seed.administrator(U1, ACME);
 * seed.role(ACME, 10, "READER", List.of("masterdata.product.read")).assign(U2, ACME, 10);
 * </pre>
 */
public final class TestSeed {

  /** Each company's ADMINISTRATOR role has id OFFSET + the company's id, clear of the ids tests pick. */
  private static final long ADMINISTRATOR_ID_OFFSET = 1_000_000;

  /** The columns every table may have, and what a seed row gets when it leaves them out. */
  private static final Set<String> STANDARD = Set.of("version", "created_at", "created_by", "updated_at",
      "updated_by", "is_enabled");

  /** Table-specific values for NOT NULL columns a test usually doesn't care about. */
  private static final Map<String, Map<String, Object>> TABLE_DEFAULTS = Map.of(
      "companies", Map.of("base_currency_code", "CAD", "default_language", "fr", "time_zone", "America/Toronto",
          "country_code", "CA"),
      "roles", Map.of("all_permissions", false));

  private final Statement st;
  private final Map<String, Set<String>> columns = new HashMap<>();
  private final LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);

  private TestSeed(Statement st) {
    this.st = st;
  }

  public static TestSeed on(Statement st) {
    return new TestSeed(st);
  }

  // ---- identity ----

  /**
   * A company, by default enabled, in CAD, French, America/Toronto and
   * Canada, with the Canadian tax data and an ADMINISTRATOR role (every
   * permission), as the README's first company. {@code more}: column, value,
   * column, value... (e.g. "is_enabled", false, "description", "Acme Inc.").
   */
  public TestSeed company(long id, String code, Object... more) throws SQLException {
    insert("companies", concat(new Object[] {"id", id, "company_id", SystemActor.COMPANY_ID, "code", code}, more));
    CanadianTaxSeed.apply(this, id);
    return role(id, administratorRoleId(id), "ADMINISTRATOR", List.of(), "name", "Administrator",
        "all_permissions", true);
  }

  /** The id of the company's ADMINISTRATOR role (company()). */
  public static long administratorRoleId(long companyId) {
    return ADMINISTRATOR_ID_OFFSET + companyId;
  }

  /** A user; {@code defaultCompanyId} may be null. */
  public TestSeed user(long id, String userNo, String name, Long defaultCompanyId, Object... more)
      throws SQLException {
    return insert("users", concat(new Object[] {"id", id, "company_id", SystemActor.COMPANY_ID, "user_no", userNo,
        "name", name, "default_company_id", defaultCompanyId}, more));
  }

  /** An enabled membership. */
  public TestSeed member(long userId, long companyId) throws SQLException {
    return member(userId, companyId, true);
  }

  public TestSeed member(long userId, long companyId, boolean enabled) throws SQLException {
    return insert("user_companies", "user_id", userId, "company_id", companyId, "is_enabled", enabled);
  }

  /** A role of the company with these permissions; its name is its code unless {@code more} says otherwise. */
  public TestSeed role(long companyId, long id, String code, List<String> permissions, Object... more)
      throws SQLException {
    insert("roles", concat(new Object[] {"company_id", companyId, "id", id, "code", code, "name", code}, more));
    for (String p : permissions) {
      insert("role_permissions", "role_id", id, "company_id", companyId, "permission", p);
    }
    return this;
  }

  /** A role of the company with every permission, like ADMINISTRATOR. */
  public TestSeed allPermissionsRole(long companyId, long id, String code) throws SQLException {
    return role(companyId, id, code, List.of(), "all_permissions", true);
  }

  /** Gives the user the role, one of the company's own (the membership must exist). */
  public TestSeed assign(long userId, long companyId, long roleId) throws SQLException {
    return insert("user_company_roles", "user_id", userId, "company_id", companyId, "role_id", roleId);
  }

  /** Gives the user the company's ADMINISTRATOR role (company()). */
  public TestSeed administrator(long userId, long companyId) throws SQLException {
    return assign(userId, companyId, administratorRoleId(companyId));
  }

  /** GRANT or DENY one permission to the user in the company. */
  public TestSeed override(long userId, long companyId, String permission, String effect) throws SQLException {
    return insert("user_permission_overrides", "user_id", userId, "company_id", companyId, "permission",
        permission, "effect", effect);
  }

  // ---- reference data ----

  /** A currency of the company. */
  public TestSeed currency(long companyId, long id, String code, String name, Object... more) throws SQLException {
    return insert("currencies", concat(new Object[] {"company_id", companyId, "id", id, "code", code, "name", name},
        more));
  }

  /** A unit of measure of the company. */
  public TestSeed unit(long companyId, long id, String code, String description, Object... more)
      throws SQLException {
    return insert("units_of_measure", concat(new Object[] {"company_id", companyId, "id", id, "code", code,
        "description", description}, more));
  }

  /** The id of the company's row with this code (tax tables, currencies, units...). */
  public long idOf(String table, long companyId, String code) throws SQLException {
    try (PreparedStatement ps = st.getConnection().prepareStatement("SELECT id FROM `" + table.replace("`", "")
        + "` WHERE company_id = ? AND code = ?")) {
      ps.setLong(1, companyId);
      ps.setString(2, code);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) {
          throw new IllegalStateException("No " + table + " " + code + " in company " + companyId);
        }
        return rs.getLong(1);
      }
    }
  }

  // ---- any table ----

  /**
   * One row: column, value, column, value... The standard columns and the
   * table's defaults are added where the table has them and the row doesn't
   * give them.
   */
  public TestSeed insert(String table, Object... columnsAndValues) throws SQLException {
    if (columnsAndValues.length % 2 != 0) {
      throw new IllegalArgumentException("columns and values must come in pairs");
    }
    Map<String, Object> row = new LinkedHashMap<>();
    for (int i = 0; i < columnsAndValues.length; i += 2) {
      row.put((String) columnsAndValues[i], columnsAndValues[i + 1]);
    }
    Set<String> tableColumns = columns(table);
    for (String c : STANDARD) {
      if (tableColumns.contains(c) && !row.containsKey(c)) {
        row.put(c, standardValue(c));
      }
    }
    TABLE_DEFAULTS.getOrDefault(table, Map.of()).forEach(row::putIfAbsent);
    for (String c : row.keySet()) {
      if (!tableColumns.contains(c)) {
        throw new IllegalArgumentException("No column " + table + "." + c);
      }
    }
    List<Object> values = new ArrayList<>(row.values());
    String sql = "INSERT INTO `" + table + "` (`" + String.join("`, `", row.keySet()) + "`) VALUES ("
        + String.join(", ", Collections.nCopies(row.size(), "?")) + ")";
    Connection c = st.getConnection();
    try (PreparedStatement ps = c.prepareStatement(sql)) {
      for (int i = 0; i < values.size(); i++) {
        ps.setObject(i + 1, values.get(i));
      }
      ps.executeUpdate();
    }
    return this;
  }

  private Object standardValue(String column) {
    return switch (column) {
      case "version" -> 0;
      case "created_at", "updated_at" -> now;
      case "created_by", "updated_by" -> SystemActor.USER_ID;
      case "is_enabled" -> true;
      default -> throw new IllegalArgumentException(column);
    };
  }

  private Set<String> columns(String table) throws SQLException {
    Set<String> known = columns.get(table);
    if (known != null) {
      return known;
    }
    Set<String> out = new HashSet<>();
    try (ResultSet rs = st.executeQuery("SELECT column_name FROM information_schema.columns "
        + "WHERE table_schema = DATABASE() AND table_name = '" + table.replace("'", "") + "'")) {
      while (rs.next()) {
        out.add(rs.getString(1));
      }
    }
    if (out.isEmpty()) {
      throw new IllegalArgumentException("No table " + table);
    }
    columns.put(table, out);
    return out;
  }

  private static Object[] concat(Object[] first, Object[] more) {
    Object[] out = new Object[first.length + more.length];
    System.arraycopy(first, 0, out, 0, first.length);
    System.arraycopy(more, 0, out, first.length, more.length);
    return out;
  }
}
