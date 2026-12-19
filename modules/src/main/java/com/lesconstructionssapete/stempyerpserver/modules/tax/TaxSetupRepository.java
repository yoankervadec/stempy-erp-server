package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Writes a company's tax data from setup profiles (docs/ARCHITECTURE.md §34);
 * the admin routes write it through the generic entity writes (§19.6). No
 * rules: TaxSetupService checks every row first. The inserts go through
 * Insert, which fills the standard columns as a generic create does (§35.1).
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

  public long insertJurisdiction(UnitOfWork uow, WriteContext ctx, String code, String name, Long parentId,
      boolean enabled) {
    return Insert.into(TaxJurisdiction.DEF)
        .set(TaxJurisdiction.CODE, code)
        .set(TaxJurisdiction.NAME, name)
        .set(TaxJurisdiction.PARENT_ID, parentId)
        .set(TaxJurisdiction.IS_ENABLED, enabled)
        .run(uow, ctx);
  }

  public long insertCategory(UnitOfWork uow, WriteContext ctx, String code, String description, boolean enabled) {
    return Insert.into(TaxCategory.DEF)
        .set(TaxCategory.CODE, code)
        .set(TaxCategory.DESCRIPTION, description)
        .set(TaxCategory.IS_ENABLED, enabled)
        .run(uow, ctx);
  }

  public long insertRate(UnitOfWork uow, WriteContext ctx, String code, String description, long jurisdictionId,
      TaxKind kind, BigDecimal rate, boolean compound, BigDecimal recoverablePercent, int calculationOrder,
      LocalDate validFrom, LocalDate validTo, boolean enabled) {
    return Insert.into(TaxRate.DEF)
        .set(TaxRate.CODE, code)
        .set(TaxRate.DESCRIPTION, description)
        .set(TaxRate.JURISDICTION_ID, jurisdictionId)
        .set(TaxRate.TAX_KIND, kind)
        .set(TaxRate.RATE, rate)
        .set(TaxRate.IS_COMPOUND, compound)
        .set(TaxRate.RECOVERABLE_PERCENT, recoverablePercent)
        .set(TaxRate.CALCULATION_ORDER, (long) calculationOrder)
        .set(TaxRate.VALID_FROM_DATE, validFrom)
        .set(TaxRate.VALID_TO_DATE, validTo)
        .set(TaxRate.IS_ENABLED, enabled)
        .run(uow, ctx);
  }

  /** A line of a new group: a rate and its place in the group. */
  public record GroupLine(long rateId, int sortOrder) {
  }

  /** A group and its lines (enabled), the lines in one batch. Returns the group's id. */
  public long insertGroup(UnitOfWork uow, WriteContext ctx, String code, String description, boolean enabled,
      List<GroupLine> lines) {
    long groupId = Insert.into(TaxGroup.DEF)
        .set(TaxGroup.CODE, code)
        .set(TaxGroup.DESCRIPTION, description)
        .set(TaxGroup.IS_ENABLED, enabled)
        .run(uow, ctx);
    Insert.into(TaxGroupLine.DEF)
        .set(TaxGroupLine.TAX_GROUP_ID, groupId)
        .set(TaxGroupLine.IS_ENABLED, true)
        .runAll(uow, ctx, lines, (row, l) -> row
            .set(TaxGroupLine.TAX_RATE_ID, l.rateId())
            .set(TaxGroupLine.SORT_ORDER, (long) l.sortOrder()));
    return groupId;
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

  public long insertRule(UnitOfWork uow, WriteContext ctx, long jurisdictionId, long categoryId, Long groupId,
      LocalDate validFrom, LocalDate validTo, boolean enabled) {
    return Insert.into(TaxRule.DEF)
        .set(TaxRule.JURISDICTION_ID, jurisdictionId)
        .set(TaxRule.TAX_CATEGORY_ID, categoryId)
        .set(TaxRule.TAX_GROUP_ID, groupId)
        .set(TaxRule.VALID_FROM_DATE, validFrom)
        .set(TaxRule.VALID_TO_DATE, validTo)
        .set(TaxRule.IS_ENABLED, enabled)
        .run(uow, ctx);
  }
}
