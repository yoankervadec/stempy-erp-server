package com.lesconstructionssapete.stempyerpserver.modules.schema;

import static org.junit.jupiter.api.Assertions.fail;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;

/**
 * The schema conventions (docs/FOUNDATION.md F2), checked on the schema the
 * migrations build, through information_schema. Each rule names the item
 * that brings the schema in line with it.
 *
 * ALLOWED lists today's violations, one entry per rule and table. An entry
 * that is no longer a violation fails the test too, so the list only shrinks:
 * the item that fixes a table deletes its entry. An empty list for a rule is
 * how its item is known to be done.
 */
class SchemaConventionsMySqlTest {

  /** Every table has company_id BIGINT UNSIGNED NOT NULL with a foreign key to companies (F7). */
  static final String COMPANY_ID = "COMPANY_ID";
  /** Every table has created_at and created_by, created_by BIGINT UNSIGNED NOT NULL, FK to users (F6). */
  static final String CREATED_BY = "CREATED_BY";
  /** updated_by, where a table has it, is BIGINT UNSIGNED NOT NULL with a foreign key to users (F6). */
  static final String UPDATED_BY = "UPDATED_BY";
  /** No CHECK constraint (F3). */
  static final String CHECK = "CHECK";
  /** No column DEFAULT (F3): the entity framework or the repository writes every value. */
  static final String DEFAULT = "DEFAULT";
  /** No ON UPDATE CURRENT_TIMESTAMP (F3). */
  static final String ON_UPDATE = "ON_UPDATE";
  /** Foreign keys neither cascade nor set null (F3). */
  static final String FK_ACTION = "FK_ACTION";
  /** No ENUM column: a Java enum's name() in a VARCHAR (F4). */
  static final String ENUM = "ENUM";
  /** No generated column (F5). */
  static final String GENERATED = "GENERATED";
  /** No TIMESTAMP column: DATETIME holding UTC (ARCHITECTURE.md, "Rules to remember"). */
  static final String TIMESTAMP = "TIMESTAMP";
  /** A table with deleted_at has is_enabled (F5). */
  static final String IS_ENABLED = "IS_ENABLED";
  /** A table with deleted_at has live_key, and every unique key but the primary key ends with it (F5). */
  static final String LIVE_KEY = "LIVE_KEY";
  /** DECIMAL columns use one of DECIMALS (F10). */
  static final String DECIMAL = "DECIMAL";

  /** The DECIMAL types in use today; F10 agrees on a short list and narrows this to it. */
  static final Set<String> DECIMALS = Set.of("decimal(19,4)", "decimal(19,6)", "decimal(19,2)", "decimal(19,3)",
      "decimal(20,10)", "decimal(9,6)", "decimal(9,2)", "decimal(7,4)", "decimal(5,2)");

  /** Today's violations: rule -> tables. */
  static final Map<String, Set<String>> ALLOWED = Map.ofEntries(
      // F7
      Map.entry(COMPANY_ID, Set.of(
          "audit_log", "companies", "currencies", "discount_limits",
          "gl_account_dimension_rules", "gl_dimension_set_entries", "idempotency_keys", "outbox",
          "role_permissions", "roles", "scheduled_job_runs", "scheduled_jobs",
          "tax_categories", "tax_group_lines", "tax_groups", "tax_jurisdictions",
          "tax_rates", "tax_rules", "units_of_measure", "user_company_roles",
          "user_credentials", "user_permission_overrides", "user_preferences", "user_sessions",
          "users")),
      // F6
      Map.entry(CREATED_BY, Set.of(
          "audit_log", "companies", "company_logos", "currencies",
          "gl_account_dimension_rules", "gl_dimension_set_entries", "gl_dimension_sets", "gl_journal_entries",
          "gl_journal_lines", "gl_periods", "idempotency_keys", "inventory_balances",
          "number_series", "number_series_counters", "outbox", "role_permissions",
          "roles", "sales_invoice_line_taxes", "scheduled_job_runs", "scheduled_jobs",
          "tax_categories", "tax_group_lines", "tax_groups", "tax_jurisdictions",
          "tax_rates", "tax_rules", "units_of_measure", "user_companies",
          "user_company_roles", "user_credentials", "user_permission_overrides", "user_preferences",
          "user_sessions")),
      // F3
      Map.entry(DEFAULT, Set.of(
          "commission_entries", "commission_plan_rates", "commission_plans", "companies",
          "currencies", "customers", "discount_limits", "exchange_rates",
          "gl_accounts", "gl_dimension_sets", "gl_dimension_values", "gl_dimensions",
          "gl_fiscal_years", "gl_journal_lines", "gl_periods", "inventory_balances",
          "inventory_category_accounts", "inventory_entries", "inventory_journal_lines", "inventory_journals",
          "inventory_setup", "inventory_value_entries", "locations", "number_series",
          "number_series_counters", "outbox", "price_change_lines", "price_changes",
          "product_barcodes", "product_categories", "product_prices", "product_sites",
          "products", "reason_codes", "roles", "sales_category_accounts",
          "sales_invoice_line_taxes", "sales_invoice_lines", "sales_invoices", "sales_setup",
          "sales_staff", "scheduled_job_runs", "scheduled_jobs", "sites",
          "tax_categories", "tax_group_lines", "tax_groups", "tax_jurisdictions",
          "tax_rates", "tax_rules", "units_of_measure", "user_companies",
          "user_company_roles", "user_credentials", "user_permission_overrides", "users")),
      // F4
      Map.entry(ENUM, Set.of(
          "gl_account_dimension_rules", "gl_accounts", "gl_periods", "number_series",
          "outbox", "scheduled_job_runs", "scheduled_jobs", "tax_rates")),
      // F3
      Map.entry(FK_ACTION, Set.of(
          "user_preferences")),
      // F5
      Map.entry(GENERATED, Set.of(
          "commission_plan_rates", "commission_plans", "discount_limits", "exchange_rates",
          "inventory_category_accounts", "inventory_setup", "number_series", "product_barcodes",
          "product_sites", "reason_codes", "sales_category_accounts", "sales_setup",
          "sales_staff", "scheduled_jobs", "user_credentials")),
      // F5
      Map.entry(IS_ENABLED, Set.of(
          "commission_entries", "commission_plan_rates", "commission_plans", "discount_limits",
          "exchange_rates", "inventory_category_accounts", "inventory_journal_lines", "inventory_journals",
          "inventory_setup", "price_change_lines", "price_changes", "product_barcodes",
          "product_sites", "sales_category_accounts", "sales_invoice_lines", "sales_invoices",
          "sales_setup")),
      // F5
      Map.entry(LIVE_KEY, Set.of(
          "commission_entries", "currencies", "customers", "gl_accounts",
          "gl_dimension_values", "gl_dimensions", "inventory_journal_lines", "inventory_journals",
          "locations", "number_series", "price_change_lines", "price_changes",
          "product_categories", "products", "roles", "sales_invoice_lines",
          "sales_invoices", "scheduled_jobs", "sites", "units_of_measure",
          "users")),
      // F3
      Map.entry(ON_UPDATE, Set.of(
          "number_series_counters", "product_categories", "products", "roles",
          "users")),
      // F6
      Map.entry(UPDATED_BY, Set.of(
          "companies", "company_logos", "currencies", "number_series",
          "roles", "scheduled_jobs", "units_of_measure")));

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

  private record ForeignKey(String name, List<String> columns, String referencedTable, String updateRule,
      String deleteRule) {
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
          SELECT k.TABLE_NAME, k.CONSTRAINT_NAME, k.COLUMN_NAME, k.REFERENCED_TABLE_NAME, r.UPDATE_RULE, r.DELETE_RULE
            FROM information_schema.KEY_COLUMN_USAGE k
            JOIN information_schema.REFERENTIAL_CONSTRAINTS r ON r.CONSTRAINT_SCHEMA = k.CONSTRAINT_SCHEMA
                 AND r.TABLE_NAME = k.TABLE_NAME AND r.CONSTRAINT_NAME = k.CONSTRAINT_NAME
           WHERE k.TABLE_SCHEMA = DATABASE() AND k.REFERENCED_TABLE_NAME IS NOT NULL
           ORDER BY k.TABLE_NAME, k.CONSTRAINT_NAME, k.ORDINAL_POSITION""", rs -> {
            String key = rs.getString(1) + "." + rs.getString(2);
            ForeignKey fk = byName.get(key);
            if (fk == null) {
              fk = new ForeignKey(rs.getString(2), new ArrayList<>(), rs.getString(4), rs.getString(5),
                  rs.getString(6));
              byName.put(key, fk);
            }
            fk.columns().add(rs.getString(3));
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
      }

      if (columns.containsKey("deleted_at")) {
        if (!columns.containsKey("is_enabled")) {
          v.add(IS_ENABLED, "deleted_at without is_enabled");
        }
        if (!columns.containsKey("live_key")) {
          v.add(LIVE_KEY, "deleted_at without live_key");
        }
        uniqueKeys.getOrDefault(table, Map.of()).forEach((name, cols) -> {
          if (!cols.get(cols.size() - 1).equals("live_key")) {
            v.add(LIVE_KEY, "unique key " + name + " " + cols + " doesn't end with live_key");
          }
        });
      }
    });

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
