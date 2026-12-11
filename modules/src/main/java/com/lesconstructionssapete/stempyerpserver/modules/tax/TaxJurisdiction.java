package com.lesconstructionssapete.stempyerpserver.modules.tax;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * Where a tax applies (tax_jurisdictions, docs/ARCHITECTURE.md §19.6): ISO
 * 3166 codes, CA for federal taxes, CA-QC... for provinces and territories,
 * under their parent. A place of supply names one by its code, so a code
 * never changes, and a jurisdiction is disabled, never deleted.
 */
public final class TaxJurisdiction extends StandardEntity {

  public static final EntityDefinition<TaxJurisdiction> DEF = Entities.defineWithoutDelete("taxJurisdiction",
      "tax_jurisdictions", TaxJurisdiction::new);

  public static final Field<TaxJurisdiction, String> CODE = DEF.string("code", "code", j -> j.code,
      (j, v) -> j.code = v).required().unique().immutable().maxLength(50).pattern(TaxSetupService.CODE_PATTERN);
  public static final Field<TaxJurisdiction, String> NAME = DEF.string("name", "name", j -> j.name,
      (j, v) -> j.name = v).required().maxLength(255);
  public static final Field<TaxJurisdiction, Long> PARENT_ID = DEF.integer("parentId", "parent_id",
      j -> j.parentId, (j, v) -> j.parentId = v);
  public static final Field<TaxJurisdiction, Boolean> IS_ENABLED = DEF.enabled(j -> j.isEnabled,
      (j, v) -> j.isEnabled = v);

  public static final Relation<TaxJurisdiction, TaxJurisdiction> PARENT_REL = DEF.manyToOne("parent",
      () -> TaxJurisdiction.DEF, "parent_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    DEF.subtitleField(NAME).listColumns(CODE, NAME, PARENT_ID, IS_ENABLED).defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private Long parentId;
  private Boolean isEnabled;
}
