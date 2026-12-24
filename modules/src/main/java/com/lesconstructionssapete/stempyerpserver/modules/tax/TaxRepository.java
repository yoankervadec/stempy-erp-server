package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxRuleSet.GroupLine;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxRuleSet.Rate;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxRuleSet.Rule;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;

/**
 * Reads a company's tax data (the tax_* tables), live enabled rows only. Each
 * company has its own rows (docs/ARCHITECTURE.md §35.3): a change to one company's
 * rates never reaches another's.
 *
 * A row that refers to a disabled row drops out with it: a group line whose
 * group or rate is disabled, a rule whose jurisdiction, category or group is.
 * Disabling a group therefore makes its rules disappear (TAX_RULE_NOT_FOUND),
 * rather than leaving rules that point nowhere. A deleted row (rates, groups,
 * their lines and rules are soft-deleted, docs/ARCHITECTURE.md §19.6) is gone
 * like a disabled one; jurisdictions and categories are never deleted.
 */
public class TaxRepository {

  public List<String> jurisdictionCodes(UnitOfWork uow, long companyId) {
    return Select.from(TaxJurisdiction.DEF).where(TaxJurisdiction.IS_ENABLED.eq(true))
        .list(uow, companyId, TaxJurisdiction.CODE);
  }

  /** Whether an enabled category has this code (the column's collation decides the case). */
  public boolean categoryEnabled(UnitOfWork uow, long companyId, String code) {
    return Select.from(TaxCategory.DEF).where(TaxCategory.CODE.eq(code)).where(TaxCategory.IS_ENABLED.eq(true))
        .exists(uow, companyId);
  }

  /** The exemption type with this code, enabled or not. */
  public java.util.Optional<TaxApi.Exemption> exemption(UnitOfWork uow, long companyId, String code) {
    return Select.from(TaxExemptionType.DEF).where(TaxExemptionType.CODE.eq(code)).first(uow, companyId)
        .map(TaxRepository::exemption);
  }

  /** The enabled exemption types, by code. */
  public List<TaxApi.Exemption> enabledExemptions(UnitOfWork uow, long companyId) {
    return Select.from(TaxExemptionType.DEF).where(TaxExemptionType.IS_ENABLED.eq(true))
        .orderBy(TaxExemptionType.CODE).list(uow, companyId).stream().map(TaxRepository::exemption).toList();
  }

  private static TaxApi.Exemption exemption(TaxExemptionType t) {
    return new TaxApi.Exemption(TaxExemptionType.CODE.get(t), TaxExemptionType.NAME.get(t), t.kinds(),
        Boolean.TRUE.equals(TaxExemptionType.NUMBER_REQUIRED.get(t)),
        Boolean.TRUE.equals(TaxExemptionType.IS_ENABLED.get(t)));
  }

  public List<String> categoryCodes(UnitOfWork uow, long companyId) {
    return Select.from(TaxCategory.DEF).where(TaxCategory.IS_ENABLED.eq(true)).list(uow, companyId, TaxCategory.CODE);
  }

  public List<String> groupCodes(UnitOfWork uow, long companyId) {
    return Select.from(TaxGroup.DEF).where(TaxGroup.IS_ENABLED.eq(true)).list(uow, companyId, TaxGroup.CODE);
  }

  public List<Rate> rates(UnitOfWork uow, long companyId) {
    return Select.from(TaxRate.DEF).where(TaxRate.IS_ENABLED.eq(true)).list(uow, companyId).stream()
        .map(r -> new Rate(TaxRate.CODE.get(r), TaxRate.DESCRIPTION.get(r), TaxRate.TAX_KIND.get(r),
            TaxRate.RATE.get(r), Boolean.TRUE.equals(TaxRate.IS_COMPOUND.get(r)), TaxRate.RECOVERABLE_PERCENT.get(r),
            TaxRate.CALCULATION_ORDER.get(r) == null ? 0 : TaxRate.CALCULATION_ORDER.get(r).intValue(),
            TaxRate.VALID_FROM_DATE.get(r), TaxRate.VALID_TO_DATE.get(r)))
        .toList();
  }

  public List<GroupLine> groupLines(UnitOfWork uow, long companyId) {
    return Jdbc.queryList(uow, """
        SELECT g.code AS group_code, r.code AS rate_code, l.sort_order
        FROM tax_group_lines l
        JOIN tax_groups g ON g.id = l.tax_group_id AND g.is_enabled AND g.deleted_at IS NULL
        JOIN tax_rates r ON r.id = l.tax_rate_id AND r.is_enabled AND r.deleted_at IS NULL
        WHERE l.company_id = ? AND l.is_enabled AND l.deleted_at IS NULL""",
        rs -> new GroupLine(rs.getString("group_code"), rs.getString("rate_code"), rs.getInt("sort_order")),
        companyId);
  }

  public List<Rule> rules(UnitOfWork uow, long companyId) {
    return Jdbc.queryList(uow, """
        SELECT j.code AS jurisdiction, c.code AS category, g.code AS group_code, u.valid_from_date, u.valid_to_date
        FROM tax_rules u
        JOIN tax_jurisdictions j ON j.id = u.jurisdiction_id AND j.is_enabled
        JOIN tax_categories c ON c.id = u.tax_category_id AND c.is_enabled
        LEFT JOIN tax_groups g ON g.id = u.tax_group_id
        WHERE u.company_id = ? AND u.is_enabled AND u.deleted_at IS NULL
          AND (u.tax_group_id IS NULL OR (g.is_enabled AND g.deleted_at IS NULL))""",
        rs -> new Rule(
            rs.getString("jurisdiction"),
            rs.getString("category"),
            rs.getString("group_code"),
            rs.getObject("valid_from_date", LocalDate.class),
            rs.getObject("valid_to_date", LocalDate.class)),
        companyId);
  }
}
