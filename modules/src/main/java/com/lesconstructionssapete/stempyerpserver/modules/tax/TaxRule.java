package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * Which tax group a supply in a jurisdiction, of a category, gets over a
 * validity (tax_rules, docs/ARCHITECTURE.md §19.6). No group means no tax
 * (zero-rated or exempt), which differs from no rule (an error). One rule at
 * most per jurisdiction, category and day: TaxRuleService refuses an overlap.
 * A rule is always for its jurisdiction and category; a different pair is a
 * new rule.
 */
public final class TaxRule extends StandardEntity {

  public static final EntityDefinition<TaxRule> DEF = Entities.define("taxRule", "tax_rules", TaxRule::new);

  public static final Field<TaxRule, Long> JURISDICTION_ID = DEF.integer("jurisdictionId", "jurisdiction_id",
      r -> r.jurisdictionId, (r, v) -> r.jurisdictionId = v).required().immutable();
  public static final Field<TaxRule, Long> TAX_CATEGORY_ID = DEF.integer("taxCategoryId", "tax_category_id",
      r -> r.taxCategoryId, (r, v) -> r.taxCategoryId = v).required().immutable();
  public static final Field<TaxRule, Long> TAX_GROUP_ID = DEF.integer("taxGroupId", "tax_group_id",
      r -> r.taxGroupId, (r, v) -> r.taxGroupId = v);
  public static final Field<TaxRule, LocalDate> VALID_FROM_DATE = DEF.date("validFromDate", "valid_from_date",
      r -> r.validFromDate, (r, v) -> r.validFromDate = v).required();
  public static final Field<TaxRule, LocalDate> VALID_TO_DATE = DEF.date("validToDate", "valid_to_date",
      r -> r.validToDate, (r, v) -> r.validToDate = v);
  public static final Field<TaxRule, Boolean> IS_ENABLED = DEF.enabled(r -> r.isEnabled, (r, v) -> r.isEnabled = v);

  public static final Relation<TaxRule, TaxJurisdiction> JURISDICTION_REL = DEF.manyToOne("jurisdiction",
      () -> TaxJurisdiction.DEF, "jurisdiction_id");
  public static final Relation<TaxRule, TaxCategory> CATEGORY_REL = DEF.manyToOne("taxCategory",
      () -> TaxCategory.DEF, "tax_category_id");
  public static final Relation<TaxRule, TaxGroup> GROUP_REL = DEF.manyToOne("taxGroup", () -> TaxGroup.DEF,
      "tax_group_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    DEF.listColumns(JURISDICTION_ID, TAX_CATEGORY_ID, TAX_GROUP_ID, VALID_FROM_DATE, VALID_TO_DATE, IS_ENABLED)
        .defaultSort(SortKey.asc(JURISDICTION_ID), SortKey.asc(TAX_CATEGORY_ID), SortKey.asc(VALID_FROM_DATE));
  }

  private Long jurisdictionId;
  private Long taxCategoryId;
  private Long taxGroupId;
  private LocalDate validFromDate;
  private LocalDate validToDate;
  private Boolean isEnabled;
}
