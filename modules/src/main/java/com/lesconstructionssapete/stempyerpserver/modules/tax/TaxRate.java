package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * One tax at one percent over a validity (tax_rates, docs/ARCHITECTURE.md
 * §19.6): GST_5, QST_9_975. A rate change is a new rate, never an edit
 * (§19.1): what the rate is (its jurisdiction, kind, percent, compounding,
 * recoverable share, order) and when it starts are fixed once created. Its
 * description and end date stay editable, so the old rate can be closed when
 * the new one starts. TaxRateService checks the dates and the deletes.
 */
public final class TaxRate extends StandardEntity {

  public static final EntityDefinition<TaxRate> DEF = Entities.define("taxRate", "tax_rates", TaxRate::new);

  public static final Field<TaxRate, String> CODE = DEF.string("code", "code", r -> r.code,
      (r, v) -> r.code = v).required().unique().immutable().maxLength(50).pattern(TaxSetupService.CODE_PATTERN);
  public static final Field<TaxRate, String> DESCRIPTION = DEF.string("description", "description",
      r -> r.description, (r, v) -> r.description = v).maxLength(255);
  public static final Field<TaxRate, Long> JURISDICTION_ID = DEF.integer("jurisdictionId", "jurisdiction_id",
      r -> r.jurisdictionId, (r, v) -> r.jurisdictionId = v).required().immutable();
  public static final Field<TaxRate, TaxKind> TAX_KIND = DEF.enumeration("taxKind", "tax_kind", TaxKind.class,
      r -> r.taxKind, (r, v) -> r.taxKind = v).required().immutable();
  public static final Field<TaxRate, BigDecimal> RATE = DEF.percent("rate", "rate", r -> r.rate,
      (r, v) -> r.rate = v).required().immutable().min("0").max("100");
  public static final Field<TaxRate, Boolean> IS_COMPOUND = DEF.bool("isCompound", "is_compound",
      r -> r.isCompound, (r, v) -> r.isCompound = v).immutable();
  public static final Field<TaxRate, BigDecimal> RECOVERABLE_PERCENT = DEF.percent("recoverablePercent",
      "recoverable_percent", r -> r.recoverablePercent, (r, v) -> r.recoverablePercent = v).required().immutable()
      .min("0").max("100");
  public static final Field<TaxRate, Long> CALCULATION_ORDER = DEF.integer("calculationOrder", "calculation_order",
      r -> r.calculationOrder, (r, v) -> r.calculationOrder = v).immutable().min("0");
  public static final Field<TaxRate, LocalDate> VALID_FROM_DATE = DEF.date("validFromDate", "valid_from_date",
      r -> r.validFromDate, (r, v) -> r.validFromDate = v).required().immutable();
  public static final Field<TaxRate, LocalDate> VALID_TO_DATE = DEF.date("validToDate", "valid_to_date",
      r -> r.validToDate, (r, v) -> r.validToDate = v);
  public static final Field<TaxRate, Boolean> IS_ENABLED = DEF.enabled(r -> r.isEnabled, (r, v) -> r.isEnabled = v);

  public static final Relation<TaxRate, TaxJurisdiction> JURISDICTION_REL = DEF.manyToOne("jurisdiction",
      () -> TaxJurisdiction.DEF, "jurisdiction_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    IS_COMPOUND.defaultValue(false);
    CALCULATION_ORDER.defaultValue(0L);
    DEF.subtitleField(DESCRIPTION)
        .listColumns(CODE, DESCRIPTION, JURISDICTION_ID, TAX_KIND, RATE, VALID_FROM_DATE, VALID_TO_DATE, IS_ENABLED)
        .defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String description;
  private Long jurisdictionId;
  private TaxKind taxKind;
  private BigDecimal rate;
  private Boolean isCompound;
  private BigDecimal recoverablePercent;
  private Long calculationOrder;
  private LocalDate validFromDate;
  private LocalDate validToDate;
  private Boolean isEnabled;
}
