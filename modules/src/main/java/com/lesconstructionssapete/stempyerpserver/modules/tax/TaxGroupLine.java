package com.lesconstructionssapete.stempyerpserver.modules.tax;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A rate of a tax group (tax_group_lines, docs/ARCHITECTURE.md §19.6), each
 * rate once per group. The sort order is only how the group lists them: the
 * rates' calculation order decides how they compound.
 */
public final class TaxGroupLine extends StandardEntity {

  public static final EntityDefinition<TaxGroupLine> DEF = Entities.define("taxGroupLine", "tax_group_lines",
      TaxGroupLine::new);

  public static final Field<TaxGroupLine, Long> TAX_GROUP_ID = DEF.integer("taxGroupId", "tax_group_id",
      l -> l.taxGroupId, (l, v) -> l.taxGroupId = v).required().immutable();
  public static final Field<TaxGroupLine, Long> TAX_RATE_ID = DEF.integer("taxRateId", "tax_rate_id",
      l -> l.taxRateId, (l, v) -> l.taxRateId = v).required();
  public static final Field<TaxGroupLine, Long> SORT_ORDER = DEF.integer("sortOrder", "sort_order",
      l -> l.sortOrder, (l, v) -> l.sortOrder = v).min("0");
  public static final Field<TaxGroupLine, Boolean> IS_ENABLED = DEF.enabled(l -> l.isEnabled,
      (l, v) -> l.isEnabled = v);

  public static final Relation<TaxGroupLine, TaxGroup> GROUP_REL = DEF.manyToOne("taxGroup", () -> TaxGroup.DEF,
      "tax_group_id");
  public static final Relation<TaxGroupLine, TaxRate> RATE_REL = DEF.manyToOne("taxRate", () -> TaxRate.DEF,
      "tax_rate_id");

  static {
    SORT_ORDER.defaultValue(0L);
    DEF.listColumns(TAX_RATE_ID, SORT_ORDER, IS_ENABLED);
  }

  private Long taxGroupId;
  private Long taxRateId;
  private Long sortOrder;
  private Boolean isEnabled;
}
