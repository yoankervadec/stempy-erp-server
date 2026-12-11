package com.lesconstructionssapete.stempyerpserver.modules.tax;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * The rates charged together (tax_groups, docs/ARCHITECTURE.md §19.6):
 * QC_GST_QST is GST_5 and QST_9_975. A rule names a group; the
 * group's rates valid on the document date apply. Edited with its lines
 * (TaxGroupLine) as one document; TaxGroupService checks them.
 */
public final class TaxGroup extends StandardEntity {

  public static final EntityDefinition<TaxGroup> DEF = Entities.define("taxGroup", "tax_groups", TaxGroup::new);

  public static final Field<TaxGroup, String> CODE = DEF.string("code", "code", g -> g.code,
      (g, v) -> g.code = v).required().unique().immutable().maxLength(50).pattern(TaxSetupService.CODE_PATTERN);
  public static final Field<TaxGroup, String> DESCRIPTION = DEF.string("description", "description",
      g -> g.description, (g, v) -> g.description = v).maxLength(255);
  public static final Field<TaxGroup, Boolean> IS_ENABLED = DEF.enabled(g -> g.isEnabled, (g, v) -> g.isEnabled = v);

  public static final Relation<TaxGroup, TaxGroupLine> LINES_REL = DEF.oneToMany("lines", () -> TaxGroupLine.DEF,
      "tax_group_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    DEF.subtitleField(DESCRIPTION).listColumns(CODE, DESCRIPTION, IS_ENABLED).defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String description;
  private Boolean isEnabled;
}
