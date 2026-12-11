package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Writes a company's tax data, the only way it is written today: from setup
 * profiles (docs/ARCHITECTURE.md §34). No rules: TaxSetupService checks every
 * row first. The tables have no version or soft delete.
 */
public class TaxSetupRepository {

  /** The tables a profile names rows of by code. */
  public enum Table {
    JURISDICTION("tax_jurisdictions"), CATEGORY("tax_categories"), RATE("tax_rates"), GROUP("tax_groups");

    private final String name;

    Table(String name) {
      this.name = name;
    }
  }

  public Optional<Long> idOf(UnitOfWork uow, Table table, long companyId, String code) {
    return Jdbc.queryFirst(uow, "SELECT id FROM " + table.name + " WHERE company_id = ? AND code = ?",
        rs -> rs.getLong(1), companyId, code);
  }

  public long insertJurisdiction(UnitOfWork uow, long companyId, String code, String name, Long parentId,
      boolean enabled, long createdBy, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO tax_jurisdictions (company_id, code, name, parent_id, is_enabled, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?, ?)""", companyId, code, name, parentId, enabled, now, createdBy);
  }

  public long insertCategory(UnitOfWork uow, long companyId, String code, String description, boolean enabled,
      long createdBy, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO tax_categories (company_id, code, description, is_enabled, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?)""", companyId, code, description, enabled, now, createdBy);
  }

  public long insertRate(UnitOfWork uow, long companyId, String code, String description, long jurisdictionId,
      TaxKind kind, BigDecimal rate, boolean compound, BigDecimal recoverablePercent, int calculationOrder,
      LocalDate validFrom, LocalDate validTo, boolean enabled, long createdBy, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO tax_rates (company_id, code, description, jurisdiction_id, tax_kind, rate, is_compound,
          recoverable_percent, calculation_order, valid_from_date, valid_to_date, is_enabled, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", companyId, code, description, jurisdictionId,
        kind.name(), rate, compound, recoverablePercent, calculationOrder, validFrom, validTo, enabled, now,
        createdBy);
  }

  public long insertGroup(UnitOfWork uow, long companyId, String code, String description, boolean enabled,
      long createdBy, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO tax_groups (company_id, code, description, is_enabled, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?)""", companyId, code, description, enabled, now, createdBy);
  }

  public void insertGroupLine(UnitOfWork uow, long companyId, long groupId, long rateId, int sortOrder,
      long createdBy, Instant now) {
    Jdbc.update(uow, """
        INSERT INTO tax_group_lines (company_id, tax_group_id, tax_rate_id, sort_order, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?)""", companyId, groupId, rateId, sortOrder, now, createdBy);
  }

  /** Whether a rule of the jurisdiction and category is valid on some day of [from, to] (to null: open). */
  public boolean ruleOverlaps(UnitOfWork uow, long companyId, long jurisdictionId, long categoryId, LocalDate from,
      LocalDate to) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM tax_rules
        WHERE company_id = ? AND jurisdiction_id = ? AND tax_category_id = ?
          AND (valid_to_date IS NULL OR valid_to_date >= ?) AND (? IS NULL OR valid_from_date <= ?)
        LIMIT 1""", rs -> true, companyId, jurisdictionId, categoryId, from, to, to).isPresent();
  }

  public long insertRule(UnitOfWork uow, long companyId, long jurisdictionId, long categoryId, Long groupId,
      LocalDate validFrom, LocalDate validTo, boolean enabled, long createdBy, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO tax_rules (company_id, jurisdiction_id, tax_category_id, tax_group_id, valid_from_date,
          valid_to_date, is_enabled, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""", companyId, jurisdictionId, categoryId, groupId, validFrom, validTo,
        enabled, now, createdBy);
  }
}
