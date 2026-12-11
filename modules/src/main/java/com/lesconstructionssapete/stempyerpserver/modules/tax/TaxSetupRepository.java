package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Writes a company's tax data from setup profiles (docs/ARCHITECTURE.md §34);
 * the admin routes write it through the generic entity writes (§19.6). No
 * rules: TaxSetupService checks every row first. Each insert writes every
 * standard column itself (§35.1): version 0, updated_* as created_*, and
 * live_key 1 on the soft-deleted tables (rates, groups, their lines, rules).
 */
public class TaxSetupRepository {

  /** The tables a profile names rows of by code. */
  public enum Table {
    JURISDICTION("tax_jurisdictions", false), CATEGORY("tax_categories", false), RATE("tax_rates", true),
    GROUP("tax_groups", true);

    private final String name;
    /** Whether its rows are soft-deleted: a deleted row's code is free again. */
    private final boolean softDeleted;

    Table(String name, boolean softDeleted) {
      this.name = name;
      this.softDeleted = softDeleted;
    }
  }

  /** The live row with this code, enabled or not. */
  public Optional<Long> idOf(UnitOfWork uow, Table table, long companyId, String code) {
    return Jdbc.queryFirst(uow, "SELECT id FROM " + table.name + " WHERE company_id = ? AND code = ?"
        + (table.softDeleted ? " AND deleted_at IS NULL" : ""), rs -> rs.getLong(1), companyId, code);
  }

  public long insertJurisdiction(UnitOfWork uow, long companyId, String code, String name, Long parentId,
      boolean enabled, long createdBy, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO tax_jurisdictions (company_id, version, code, name, parent_id, is_enabled, created_at, created_by,
          updated_at, updated_by)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?)""", companyId, code, name, parentId, enabled, now, createdBy, now,
        createdBy);
  }

  public long insertCategory(UnitOfWork uow, long companyId, String code, String description, boolean enabled,
      long createdBy, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO tax_categories (company_id, version, code, description, is_enabled, created_at, created_by,
          updated_at, updated_by)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?)""", companyId, code, description, enabled, now, createdBy, now,
        createdBy);
  }

  public long insertRate(UnitOfWork uow, long companyId, String code, String description, long jurisdictionId,
      TaxKind kind, BigDecimal rate, boolean compound, BigDecimal recoverablePercent, int calculationOrder,
      LocalDate validFrom, LocalDate validTo, boolean enabled, long createdBy, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO tax_rates (company_id, version, code, description, jurisdiction_id, tax_kind, rate, is_compound,
          recoverable_percent, calculation_order, valid_from_date, valid_to_date, is_enabled, created_at, created_by,
          updated_at, updated_by, live_key)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)""", companyId, code, description,
        jurisdictionId, kind.name(), rate, compound, recoverablePercent, calculationOrder, validFrom, validTo, enabled,
        now, createdBy, now, createdBy);
  }

  public long insertGroup(UnitOfWork uow, long companyId, String code, String description, boolean enabled,
      long createdBy, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO tax_groups (company_id, version, code, description, is_enabled, created_at, created_by, updated_at,
          updated_by, live_key)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, 1)""", companyId, code, description, enabled, now, createdBy, now,
        createdBy);
  }

  public void insertGroupLine(UnitOfWork uow, long companyId, long groupId, long rateId, int sortOrder,
      long createdBy, Instant now) {
    Jdbc.update(uow, """
        INSERT INTO tax_group_lines (company_id, version, tax_group_id, tax_rate_id, sort_order, is_enabled, created_at,
          created_by, updated_at, updated_by, live_key)
        VALUES (?, 0, ?, ?, ?, TRUE, ?, ?, ?, ?, 1)""", companyId, groupId, rateId, sortOrder, now, createdBy, now,
        createdBy);
  }

  /**
   * Whether a live rule of the jurisdiction and category, enabled or not, is
   * valid on some day of [from, to] (to null: open). {@code exceptId}: the
   * rule being edited, which doesn't overlap itself; null for a new rule.
   */
  public boolean ruleOverlaps(UnitOfWork uow, long companyId, long jurisdictionId, long categoryId, LocalDate from,
      LocalDate to, Long exceptId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM tax_rules
        WHERE company_id = ? AND jurisdiction_id = ? AND tax_category_id = ? AND deleted_at IS NULL
          AND (? IS NULL OR id <> ?)
          AND (valid_to_date IS NULL OR valid_to_date >= ?) AND (? IS NULL OR valid_from_date <= ?)
        LIMIT 1""", rs -> true, companyId, jurisdictionId, categoryId, exceptId, exceptId, from, to, to)
        .isPresent();
  }

  public long insertRule(UnitOfWork uow, long companyId, long jurisdictionId, long categoryId, Long groupId,
      LocalDate validFrom, LocalDate validTo, boolean enabled, long createdBy, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO tax_rules (company_id, version, jurisdiction_id, tax_category_id, tax_group_id, valid_from_date,
          valid_to_date, is_enabled, created_at, created_by, updated_at, updated_by, live_key)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1)""", companyId, jurisdictionId, categoryId, groupId, validFrom,
        validTo, enabled, now, createdBy, now, createdBy);
  }
}
