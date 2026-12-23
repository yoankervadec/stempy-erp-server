package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.util.EnumSet;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * Why a customer or a document pays less tax (tax_exemption_types,
 * docs/ARCHITECTURE.md §19.7): a status card, an export... It names the kinds
 * of tax it takes off, in every province, and whether its certificate number
 * is required. Customers and documents keep the code (their foreign keys name
 * it), so a code never changes, and a type is disabled, never deleted.
 */
public final class TaxExemptionType extends StandardEntity {

  /** Upper-case letters, digits and '_', starting with a letter or digit: FIRST_NATIONS, EXPORT. */
  static final String CODE_PATTERN = "[A-Z0-9][A-Z0-9_]{0,19}";

  public static final EntityDefinition<TaxExemptionType> DEF = Entities.defineWithoutDelete("taxExemptionType",
      "tax_exemption_types", TaxExemptionType::new);

  public static final Field<TaxExemptionType, String> CODE = DEF.string("code", "code", t -> t.code,
      (t, v) -> t.code = v).required().unique().immutable().maxLength(20).pattern(CODE_PATTERN);
  public static final Field<TaxExemptionType, String> NAME = DEF.string("name", "name", t -> t.name,
      (t, v) -> t.name = v).required().maxLength(255);
  public static final Field<TaxExemptionType, Boolean> EXEMPT_GST = DEF.bool("exemptGst", "exempt_gst",
      t -> t.exemptGst, (t, v) -> t.exemptGst = v);
  public static final Field<TaxExemptionType, Boolean> EXEMPT_HST = DEF.bool("exemptHst", "exempt_hst",
      t -> t.exemptHst, (t, v) -> t.exemptHst = v);
  public static final Field<TaxExemptionType, Boolean> EXEMPT_QST = DEF.bool("exemptQst", "exempt_qst",
      t -> t.exemptQst, (t, v) -> t.exemptQst = v);
  public static final Field<TaxExemptionType, Boolean> EXEMPT_PST = DEF.bool("exemptPst", "exempt_pst",
      t -> t.exemptPst, (t, v) -> t.exemptPst = v);
  /** A document with this exemption posts only with its certificate number. */
  public static final Field<TaxExemptionType, Boolean> NUMBER_REQUIRED = DEF.bool("numberRequired",
      "number_required", t -> t.numberRequired, (t, v) -> t.numberRequired = v);
  public static final Field<TaxExemptionType, Boolean> IS_ENABLED = DEF.enabled(t -> t.isEnabled,
      (t, v) -> t.isEnabled = v);

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    for (Field<TaxExemptionType, Boolean> f : java.util.List.of(EXEMPT_GST, EXEMPT_HST, EXEMPT_QST, EXEMPT_PST,
        NUMBER_REQUIRED)) {
      f.defaultValue(Boolean.FALSE);
    }
    DEF.subtitleField(NAME).listColumns(CODE, NAME, NUMBER_REQUIRED, IS_ENABLED).defaultSort(SortKey.asc(CODE));
  }

  /** The kinds of tax it takes off. */
  Set<TaxKind> kinds() {
    Set<TaxKind> out = EnumSet.noneOf(TaxKind.class);
    if (Boolean.TRUE.equals(exemptGst)) {
      out.add(TaxKind.GST);
    }
    if (Boolean.TRUE.equals(exemptHst)) {
      out.add(TaxKind.HST);
    }
    if (Boolean.TRUE.equals(exemptQst)) {
      out.add(TaxKind.QST);
    }
    if (Boolean.TRUE.equals(exemptPst)) {
      out.add(TaxKind.PST);
    }
    return out;
  }

  private String code;
  private String name;
  private Boolean exemptGst;
  private Boolean exemptHst;
  private Boolean exemptQst;
  private Boolean exemptPst;
  private Boolean numberRequired;
  private Boolean isEnabled;
}
