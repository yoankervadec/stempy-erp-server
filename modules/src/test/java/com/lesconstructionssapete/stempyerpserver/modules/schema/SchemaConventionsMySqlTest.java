package com.lesconstructionssapete.stempyerpserver.modules.schema;

import static org.junit.jupiter.api.Assertions.fail;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.entity.DecimalKind;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;

/**
 * The schema conventions (docs/ARCHITECTURE.md §35.8), checked on the schema the
 * migrations build, through information_schema. Each rule names the section
 * that explains it.
 *
 * ALLOWED lists accepted violations, one entry per rule and table; it is
 * empty. An entry that is no longer a violation fails the test too, so the
 * list only shrinks.
 */
class SchemaConventionsMySqlTest {

  /** Every table has company_id BIGINT UNSIGNED NOT NULL with a foreign key to companies (§35.3). */
  static final String COMPANY_ID = "COMPANY_ID";
  /**
   * A foreign key to any table but users and companies (the SYSTEM-owned ones a row of any company points at)
   * pairs company_id with company_id, so a row can only point at a row of its own company (§35.3).
   */
  static final String COMPANY_FK = "COMPANY_FK";
  /** Every table has created_at and created_by, created_by BIGINT UNSIGNED NOT NULL, FK to users (§35.2). */
  static final String CREATED_BY = "CREATED_BY";
  /** updated_by, where a table has it, is BIGINT UNSIGNED NOT NULL with a foreign key to users (§35.2). */
  static final String UPDATED_BY = "UPDATED_BY";
  /** No CHECK constraint (§35.1). */
  static final String CHECK = "CHECK";
  /** No column DEFAULT (§35.1): the entity framework or the repository writes every value. */
  static final String DEFAULT = "DEFAULT";
  /** No ON UPDATE CURRENT_TIMESTAMP (§35.1). */
  static final String ON_UPDATE = "ON_UPDATE";
  /** Foreign keys neither cascade nor set null (§35.1). */
  static final String FK_ACTION = "FK_ACTION";
  /** No ENUM column: a Java enum's name() in a VARCHAR (§35.4). */
  static final String ENUM = "ENUM";
  /** No generated column (§35.5). */
  static final String GENERATED = "GENERATED";
  /** No TIMESTAMP column: DATETIME holding UTC (§35.6). */
  static final String TIMESTAMP = "TIMESTAMP";
  /**
   * A table with deleted_at has is_enabled, except NO_IS_ENABLED; an entity declares it with enabled(...) where
   * its table has the column, and only there (§35.5).
   */
  static final String IS_ENABLED = "IS_ENABLED";
  /**
   * A table with deleted_at has live_key, and every unique key ends with it (§35.5), but the primary key and those
   * that contain it: (company_id, id), the target of the company-consistency references (§35.3, §35.3), is unique
   * whatever live_key says.
   */
  static final String LIVE_KEY = "LIVE_KEY";
  /**
   * A unique() field has the unique key it promises: the company column (if the entity has one), the field's
   * column, then live_key on a soft-deleted entity (§35.5).
   */
  static final String UNIQUE = "UNIQUE";
  /**
   * A DECIMAL column has the type of a DecimalKind, and an entity's decimal field has its kind's type (§35.6).
   */
  static final String DECIMAL = "DECIMAL";

  /** The DECIMAL types the kinds use (§35.6, decided 2026-12-11): four. */
  static final Set<String> DECIMALS = Arrays.stream(DecimalKind.values()).map(DecimalKind::columnType)
      .collect(Collectors.toUnmodifiableSet());

  /**
   * Soft-deleted tables without is_enabled, for good (§35.5, decided 2026-12-09): documents and their lines have a
   * status, the setup tables one row per company, so "disabled" means nothing there.
   */
  static final Set<String> NO_IS_ENABLED = Set.of("commission_entries", "inventory_journal_lines",
      "inventory_journals", "inventory_setup", "pos_cash_movements", "pos_session_counts", "pos_sessions",
      "pos_customer_order_lines", "pos_customer_orders", "pos_transaction_lines", "pos_transactions",
      "pos_setup", "price_change_lines", "price_changes", "product_units",
      "sales_invoice_lines", "sales_invoices", "sales_order_lines", "sales_orders", "sales_setup");

  /** Today's violations: rule -> tables. */
  static final Map<String, Set<String>> ALLOWED = Map.of();

  /**
   * The tables a company-scoped row may reference with a single column: SYSTEM owns their rows. A session is the
   * user's, whatever company each request picks (company_id is always SYSTEM's), so a POS session may point at its
   * parent session.
   */
  private static final Set<String> SYSTEM_TARGETS = Set.of("users", "companies", "user_sessions");

  /**
   * The column that holds the company a row's references belong to, where it isn't company_id (§35.3, decided
   * 2026-12-12): a POS session's employee and workstation are pos_company_id's, its company_id being SYSTEM's.
   */
  private static final Map<String, String> REFERENCING_COMPANY = Map.of("user_sessions", "pos_company_id");

  private static final Set<String> NOT_CHECKED = Set.of("flyway_schema_history");

  private static MySqlTestStack stack;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SchemaConventionsMySqlTest.class, AuthSettings.defaults(), st -> {
    });
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private record Column(String name, String columnType, String dataType, boolean nullable, String defaultValue,
      String extra, String generation) {
  }

  private record ForeignKey(String name, List<String> columns, List<String> referencedColumns,
      String referencedTable, String updateRule, String deleteRule) {
  }

  @Test
  void theSchemaFollowsTheConventions() throws SQLException {
    Map<String, Map<String, Column>> tables = new TreeMap<>();
    Map<String, List<ForeignKey>> foreignKeys = new HashMap<>();
    Map<String, Map<String, List<String>>> uniqueKeys = new HashMap<>();
    Map<String, List<String>> checks = new HashMap<>();
    try (Connection c = stack.dataSource().getConnection()) {
      query(c, """
          SELECT c.TABLE_NAME, c.COLUMN_NAME, c.COLUMN_TYPE, c.DATA_TYPE, c.IS_NULLABLE, c.COLUMN_DEFAULT, c.EXTRA,
                 c.GENERATION_EXPRESSION
            FROM information_schema.COLUMNS c
            JOIN information_schema.TABLES t ON t.TABLE_SCHEMA = c.TABLE_SCHEMA AND t.TABLE_NAME = c.TABLE_NAME
           WHERE c.TABLE_SCHEMA = DATABASE() AND t.TABLE_TYPE = 'BASE TABLE'
           ORDER BY c.TABLE_NAME, c.ORDINAL_POSITION""", rs -> tables
          .computeIfAbsent(rs.getString(1), k -> new LinkedHashMap<>())
          .put(rs.getString(2), new Column(rs.getString(2), rs.getString(3), rs.getString(4),
              "YES".equals(rs.getString(5)), rs.getString(6), rs.getString(7), rs.getString(8))));
      Map<String, ForeignKey> byName = new LinkedHashMap<>();
      query(c, """
          SELECT k.TABLE_NAME, k.CONSTRAINT_NAME, k.COLUMN_NAME, k.REFERENCED_TABLE_NAME, r.UPDATE_RULE, r.DELETE_RULE,
                 k.REFERENCED_COLUMN_NAME
            FROM information_schema.KEY_COLUMN_USAGE k
            JOIN information_schema.REFERENTIAL_CONSTRAINTS r ON r.CONSTRAINT_SCHEMA = k.CONSTRAINT_SCHEMA
                 AND r.TABLE_NAME = k.TABLE_NAME AND r.CONSTRAINT_NAME = k.CONSTRAINT_NAME
           WHERE k.TABLE_SCHEMA = DATABASE() AND k.REFERENCED_TABLE_NAME IS NOT NULL
           ORDER BY k.TABLE_NAME, k.CONSTRAINT_NAME, k.ORDINAL_POSITION""", rs -> {
            String key = rs.getString(1) + "." + rs.getString(2);
            ForeignKey fk = byName.get(key);
            if (fk == null) {
              fk = new ForeignKey(rs.getString(2), new ArrayList<>(), new ArrayList<>(), rs.getString(4),
                  rs.getString(5), rs.getString(6));
              byName.put(key, fk);
            }
            fk.columns().add(rs.getString(3));
            fk.referencedColumns().add(rs.getString(7));
          });
      byName.forEach((k, fk) -> foreignKeys.computeIfAbsent(k.substring(0, k.indexOf('.')), t -> new ArrayList<>())
          .add(fk));
      query(c, """
          SELECT TABLE_NAME, INDEX_NAME, COLUMN_NAME
            FROM information_schema.STATISTICS
           WHERE TABLE_SCHEMA = DATABASE() AND NON_UNIQUE = 0 AND INDEX_NAME <> 'PRIMARY'
           ORDER BY TABLE_NAME, INDEX_NAME, SEQ_IN_INDEX""", rs -> uniqueKeys
          .computeIfAbsent(rs.getString(1), k -> new TreeMap<>())
          .computeIfAbsent(rs.getString(2), k -> new ArrayList<>()).add(rs.getString(3)));
      query(c, """
          SELECT TABLE_NAME, CONSTRAINT_NAME
            FROM information_schema.TABLE_CONSTRAINTS
           WHERE TABLE_SCHEMA = DATABASE() AND CONSTRAINT_TYPE = 'CHECK'""", rs -> checks
          .computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(rs.getString(2)));
    }

    // rule -> table -> what is wrong
    Map<String, Map<String, List<String>>> found = new TreeMap<>();
    tables.forEach((table, columns) -> {
      if (NOT_CHECKED.contains(table)) {
        return;
      }
      List<ForeignKey> fks = foreignKeys.getOrDefault(table, List.of());
      Violations v = new Violations(found, table);

      Column company = columns.get("company_id");
      if (company == null) {
        v.add(COMPANY_ID, "no company_id");
      } else {
        notNullId(v, COMPANY_ID, company);
        if (fks.stream().noneMatch(fk -> fk.columns().contains("company_id") && fk.referencedTable().equals("companies"))) {
          v.add(COMPANY_ID, "company_id has no foreign key to companies");
        }
      }

      if (!columns.containsKey("created_at")) {
        v.add(CREATED_BY, "no created_at");
      }
      userColumn(v, CREATED_BY, columns.get("created_by"), fks, true);
      userColumn(v, UPDATED_BY, columns.get("updated_by"), fks, false);

      checks.getOrDefault(table, List.of()).forEach(name -> v.add(CHECK, name));
      for (Column col : columns.values()) {
        if (col.defaultValue() != null) {
          v.add(DEFAULT, col.name());
        }
        if (col.extra().toLowerCase(Locale.ROOT).contains("on update")) {
          v.add(ON_UPDATE, col.name());
        }
        if (col.dataType().equals("enum")) {
          v.add(ENUM, col.name());
        }
        if (col.generation() != null && !col.generation().isEmpty()) {
          v.add(GENERATED, col.name());
        }
        if (col.dataType().equals("timestamp")) {
          v.add(TIMESTAMP, col.name());
        }
        if (col.dataType().equals("decimal") && !DECIMALS.contains(col.columnType())) {
          v.add(DECIMAL, col.name() + " " + col.columnType());
        }
      }
      for (ForeignKey fk : fks) {
        if (!restricts(fk.updateRule()) || !restricts(fk.deleteRule())) {
          v.add(FK_ACTION, fk.columns() + " ON UPDATE " + fk.updateRule() + " ON DELETE " + fk.deleteRule());
        }
        if (!SYSTEM_TARGETS.contains(fk.referencedTable())) {
          String own = REFERENCING_COMPANY.getOrDefault(table, "company_id");
          int i = fk.columns().indexOf(own);
          if (i < 0 || !fk.referencedColumns().get(i).equals("company_id")) {
            v.add(COMPANY_FK, fk.columns() + " -> " + fk.referencedTable() + fk.referencedColumns()
                + " doesn't pair " + own + " with company_id");
          }
        }
      }

      if (columns.containsKey("deleted_at")) {
        if (!columns.containsKey("is_enabled") && !NO_IS_ENABLED.contains(table)) {
          v.add(IS_ENABLED, "deleted_at without is_enabled");
        }
        if (columns.containsKey("is_enabled") && NO_IS_ENABLED.contains(table)) {
          v.add(IS_ENABLED, "is_enabled on a table listed in NO_IS_ENABLED");
        }
        if (!columns.containsKey("live_key")) {
          v.add(LIVE_KEY, "deleted_at without live_key");
        }
        uniqueKeys.getOrDefault(table, Map.of()).forEach((name, cols) -> {
          if (!cols.get(cols.size() - 1).equals("live_key") && !cols.contains("id")) {
            v.add(LIVE_KEY, "unique key " + name + " " + cols + " doesn't end with live_key");
          }
        });
      }
    });

    for (EntityDefinition<?> def : stack.host().entities().all()) {
      Map<String, Column> columns = tables.get(def.table());
      if (columns == null || NOT_CHECKED.contains(def.table())) {
        continue;
      }
      Violations v = new Violations(found, def.table());
      boolean declared = def.enabledField().isPresent();
      if (columns.containsKey("is_enabled") != declared) {
        v.add(IS_ENABLED, def.name() + (declared ? " declares enabled(...) without is_enabled"
            : " has is_enabled but doesn't declare it with enabled(...)"));
      }
      for (Field<?, ?> f : def.fields()) {
        Column col = columns.get(f.column());
        if (f.decimalKind() != null && col != null && !col.columnType().equals(f.decimalKind().columnType())) {
          v.add(DECIMAL, def.name() + "." + f.name() + " is " + f.decimalKind() + ", "
              + f.decimalKind().columnType() + ", but its column is " + col.columnType());
        }
        if (!f.isUnique()) {
          continue;
        }
        List<String> expected = new ArrayList<>();
        if (def.companyColumn() != null) {
          expected.add(def.companyColumn());
        }
        expected.add(f.column());
        if (def.liveKeyColumn() != null) {
          expected.add(def.liveKeyColumn());
        }
        if (!uniqueKeys.getOrDefault(def.table(), Map.of()).containsValue(expected)) {
          v.add(UNIQUE, def.name() + "." + f.name() + " is unique() but no unique key is " + expected);
        }
      }
    }

    List<String> problems = new ArrayList<>();
    found.forEach((rule, byTable) -> byTable.forEach((table, what) -> {
      if (!ALLOWED.getOrDefault(rule, Set.of()).contains(table)) {
        problems.add(rule + " " + table + ": " + String.join("; ", what));
      }
    }));
    ALLOWED.forEach((rule, allowedTables) -> allowedTables.forEach(table -> {
      if (!found.getOrDefault(rule, Map.of()).containsKey(table)) {
        problems.add(rule + " " + table + ": allowed but no longer a violation; delete it from ALLOWED");
      }
    }));
    if (!problems.isEmpty()) {
      fail(problems.size() + " schema convention problem(s):\n  " + String.join("\n  ", problems)
          + "\n\nToday's violations as ALLOWED entries:\n" + allowedEntries(found));
    }
  }

  private static void notNullId(Violations v, String rule, Column col) {
    if (!col.columnType().equals("bigint unsigned") || col.nullable()) {
      v.add(rule, col.name() + " is " + col.columnType() + (col.nullable() ? " NULL" : " NOT NULL")
          + ", not bigint unsigned NOT NULL");
    }
  }

  private static void userColumn(Violations v, String rule, Column col, List<ForeignKey> fks, boolean required) {
    String name = rule.equals(CREATED_BY) ? "created_by" : "updated_by";
    if (col == null) {
      if (required) {
        v.add(rule, "no " + name);
      }
      return;
    }
    notNullId(v, rule, col);
    if (fks.stream().noneMatch(fk -> fk.columns().equals(List.of(name)) && fk.referencedTable().equals("users"))) {
      v.add(rule, name + " has no foreign key to users");
    }
  }

  private static boolean restricts(String rule) {
    return rule.equals("RESTRICT") || rule.equals("NO ACTION");
  }

  private static String allowedEntries(Map<String, Map<String, List<String>>> found) {
    StringBuilder sb = new StringBuilder();
    found.forEach((rule, byTable) -> {
      sb.append("      Map.entry(").append(rule).append(", Set.of(");
      List<String> names = new ArrayList<>(new TreeSet<>(byTable.keySet()));
      for (int i = 0; i < names.size(); i++) {
        sb.append(i % 4 == 0 ? "\n          " : " ").append('"').append(names.get(i)).append('"')
            .append(i < names.size() - 1 ? "," : "");
      }
      sb.append(")),\n");
    });
    return sb.toString();
  }

  private static final class Violations {
    private final Map<String, Map<String, List<String>>> found;
    private final String table;

    Violations(Map<String, Map<String, List<String>>> found, String table) {
      this.found = found;
      this.table = table;
    }

    void add(String rule, String what) {
      found.computeIfAbsent(rule, k -> new TreeMap<>()).computeIfAbsent(table, k -> new ArrayList<>()).add(what);
    }
  }

  @FunctionalInterface
  private interface RowHandler {
    void row(ResultSet rs) throws SQLException;
  }

  private static void query(Connection c, String sql, RowHandler handler) throws SQLException {
    try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
      while (rs.next()) {
        handler.row(rs);
      }
    }
  }
}
