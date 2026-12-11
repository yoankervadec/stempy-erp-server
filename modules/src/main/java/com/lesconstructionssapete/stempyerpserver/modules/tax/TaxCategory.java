package com.lesconstructionssapete.stempyerpserver.modules.tax;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * What kind of supply a line is, for tax (tax_categories,
 * docs/ARCHITECTURE.md §19.6): STANDARD, ZERO_RATED, EXEMPT... Products and
 * document lines keep the code (their foreign keys name it), so a code never
 * changes, and a category is disabled, never deleted.
 */
public final class TaxCategory extends StandardEntity {

  public static final EntityDefinition<TaxCategory> DEF = Entities.defineWithoutDelete("taxCategory",
      "tax_categories", TaxCategory::new);

  public static final Field<TaxCategory, String> CODE = DEF.string("code", "code", c -> c.code,
      (c, v) -> c.code = v).required().unique().immutable().maxLength(50).pattern(TaxSetupService.CODE_PATTERN);
  public static final Field<TaxCategory, String> DESCRIPTION = DEF.string("description", "description",
      c -> c.description, (c, v) -> c.description = v).maxLength(255);
  public static final Field<TaxCategory, Boolean> IS_ENABLED = DEF.enabled(c -> c.isEnabled,
      (c, v) -> c.isEnabled = v);

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    DEF.subtitleField(DESCRIPTION).listColumns(CODE, DESCRIPTION, IS_ENABLED).defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String description;
  private Boolean isEnabled;
}
