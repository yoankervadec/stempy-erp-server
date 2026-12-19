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

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanySetupApi;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * The one place tests insert their companies, users, memberships, roles,
 * currencies and units (docs/ARCHITECTURE.md §35.2, §35.3, §34). Each insert writes
 * every NOT NULL column: what the test gives, then the standard columns it
 * left out (version 0, created_at / updated_at now, created_by / updated_by
 * SYSTEM, is_enabled TRUE), then the table's defaults below. A schema change
 * to these tables is made here, not in every test.
 *
 * The SYSTEM user and the SYSTEM company hold id 1, so a test's own companies
 * and users start at 2. A company is filled from setup profiles like a real
 * one (CompanySetupApi.apply, through the modules' own writes): base (its
 * base currency, the units UN, H, KG, M, M2, M3, L, its ADMINISTRATOR role)
 * and ca-tax (the Canadian tax data), plus ca-accounts (a chart of accounts,
 * the sales and inventory setup) with companyWith. Their ids come from the
 * database: look them up by code (idOf, MySqlTestStack.idOf). Other roles,
 * currencies and units come from role(), currency(), unit(). A role is
 * assigned in its own company only (§16.2). Runs inside MySqlTestStack's
 * seeder, with foreign key checks off; live_key is set by the stack
 * afterwards.
 *
 * <pre>
 * seed.company(ACME, "ACME");
 * seed.user(U1, "U1", "Admin", ACME);
 * seed.member(U1, ACME);
 * seed.administrator(U1, ACME);
 * seed.role(ACME, 10, "READER", List.of("masterdata.product.read")).assign(U2, ACME, 10);
 * </pre>
 */
public final class TestSeed {

  /** What company() fills a company from, besides base. */
  public static final List<String> PROFILES = List.of("ca-tax");

  /** PROFILES and a chart of accounts with the sales and inventory setup: a company that can post. */
  public static final List<String> WITH_ACCOUNTS = List.of("ca-tax", "ca-accounts");

  /** The columns every table may have, and what a seed row gets when it leaves them out. */
  private static final Set<String> STANDARD = Set.of("version", "created_at", "created_by", "updated_at",
      "updated_by", "is_enabled");

  /** Table-specific values for NOT NULL columns a test usually doesn't care about. */
  private static final Map<String, Map<String, Object>> TABLE_DEFAULTS = Map.of(
      "companies", Map.of("base_currency_code", "CAD", "default_language", "fr", "time_zone", "America/Toronto",
          "country_code", "CA"),
      "roles", Map.of("all_permissions", false));

  private final Statement st;
  private final ServiceRegistry services;
  private final Map<String, Set<String>> columns = new HashMap<>();
  private final LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS);

  private TestSeed(Statement st, ServiceRegistry services) {
    this.st = st;
    this.services = services;
  }

  static TestSeed on(Statement st, ServiceRegistry services) {
    return new TestSeed(st, services);
  }

  /** The seeding connection's statement, for SQL of the test's own (foreign key checks off). */
  public Statement st() {
    return st;
  }

  /** Runs one statement of the test's own. */
  public TestSeed sql(String sql) throws SQLException {
    st.execute(sql);
    return this;
  }

  // ---- identity ----

  /**
   * A company, by default enabled, in CAD, French, America/Toronto and
   * Canada, filled from base and PROFILES. {@code more}: column, value,
   * column, value... (e.g. "is_enabled", false, "description", "Acme Inc.").
   */
  public TestSeed company(long id, String code, Object... more) throws SQLException {
    return companyWith(id, code, PROFILES, more);
  }

  /**
   * As company(), filled from base and {@code profiles}. The company row is
   * committed first: the setup writes in a transaction of its own, as SYSTEM.
   */
  public TestSeed companyWith(long id, String code, List<String> profiles, Object... more) throws SQLException {
    insert("companies", concat(new Object[] {"id", id, "company_id", SystemActor.COMPANY_ID, "code", code}, more));
    st.getConnection().commit();
    services.get(CompanySetupApi.class).apply(id, profiles, SystemActor.USER_ID);
    return this;
  }

  /** The id of the company's ADMINISTRATOR role (from the base profile). */
  public long administratorRoleId(long companyId) throws SQLException {
    return idOf("roles", companyId, "ADMINISTRATOR");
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

  /** Gives the user the company's ADMINISTRATOR role (from the base profile). */
  public TestSeed administrator(long userId, long companyId) throws SQLException {
    return assign(userId, companyId, administratorRoleId(companyId));
  }

  /** GRANT or DENY one permission to the user in the company. */
  public TestSeed override(long userId, long companyId, String permission, String effect) throws SQLException {
    return insert("user_permission_overrides", "user_id", userId, "company_id", companyId, "permission",
        permission, "effect", effect);
  }

  // ---- reference data ----

  /** A currency of the company, its id the database's (look it up by code). */
  public TestSeed currency(long companyId, String code, String name, Object... more) throws SQLException {
    return insert("currencies", concat(new Object[] {"company_id", companyId, "code", code, "name", name}, more));
  }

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

  /** The company's store "STORE" (a STORE site), made on first use: employees' home store. */
  public long store(long companyId) throws SQLException {
    try {
      return idOf("sites", companyId, "STORE");
    } catch (IllegalStateException none) {
      insert("sites", "company_id", companyId, "code", "STORE", "name", "Store", "kind", "STORE",
          "country_code", "CA");
      return idOf("sites", companyId, "STORE");
    }
  }

  /**
   * An employee of the company (§37), at its store "STORE" (made on first
   * use); userId null: no user account. Their sales go to them (§33.11).
   */
  public TestSeed employee(long companyId, String employeeNo, String name, Long userId, Object... more)
      throws SQLException {
    return insert("employees", concat(new Object[] {"company_id", companyId, "employee_no", employeeNo, "name", name,
        "user_id", userId, "home_site_id", store(companyId)}, more));
  }

  /** The id of the company's row with this code (tax tables, currencies, units, roles...). */
  public long idOf(String table, long companyId, String code) throws SQLException {
    return idOf(st.getConnection(), table, "code", companyId, code);
  }

  /** As idOf, by another code column (gl_accounts.account_no...); live rows only where rows are deleted. */
  static long idOf(Connection c, String table, String column, long companyId, String code) throws SQLException {
    String t = table.replace("`", "");
    boolean softDeleted = false;
    try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM information_schema.columns "
        + "WHERE table_schema = DATABASE() AND table_name = ? AND column_name = 'deleted_at'")) {
      ps.setString(1, t);
      try (ResultSet rs = ps.executeQuery()) {
        softDeleted = rs.next();
      }
    }
    try (PreparedStatement ps = c.prepareStatement("SELECT id FROM `" + t + "` WHERE company_id = ? AND `"
        + column.replace("`", "") + "` = ?" + (softDeleted ? " AND deleted_at IS NULL" : ""))) {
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

  /**
   * Points every product inserted so far by hand at its own company's UN and
   * CAD (the base profile's rows, whose ids the database chose): for seeds
   * that write products with SQL of their own, placeholder ids included.
   */
  public TestSeed productsInBaseUnitAndCurrency() throws SQLException {
    st.executeUpdate("""
        UPDATE products p
        SET unit_of_measure_id = (SELECT u.id FROM units_of_measure u WHERE u.company_id = p.company_id
                                  AND u.code = 'UN'),
            currency_id = (SELECT c.id FROM currencies c WHERE c.company_id = p.company_id AND c.code = 'CAD')""");
    st.executeUpdate("UPDATE products SET sales_unit_id = unit_of_measure_id, price_unit_id = unit_of_measure_id");
    return this;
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
