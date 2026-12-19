package com.lesconstructionssapete.stempyerpserver.modules.masterdata.units;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A unit things are counted, sold or stocked in: UN, BOX, KG, M
 * (units_of_measure, docs/ARCHITECTURE.md §24). Each company's own rows
 * (docs/ARCHITECTURE.md §35.3). Plain master data: the generic entity routes read
 * and write it.
 *
 * The code is unique in the company and can be corrected later (products point at the id).
 * Units are disabled, never deleted. Conversions are per product (product_units, §33.17):
 * a board foot of one size of lumber isn't a board foot of another.
 */
public class UnitOfMeasure extends StandardEntity {

  /** Upper case letters and digits, starting with a letter: UN, BOX, KG, M2. */
  public static final String CODE_PATTERN = "[A-Z][A-Z0-9]{0,9}";

  public static final EntityDefinition<UnitOfMeasure> DEF = Entities.define("unitOfMeasure",
      "units_of_measure", UnitOfMeasure::new);

  public static final Field<UnitOfMeasure, String> CODE = DEF.string(
      "code", "code", UnitOfMeasure::code, UnitOfMeasure::setCode)
      .required().unique().maxLength(10).pattern(CODE_PATTERN);

  public static final Field<UnitOfMeasure, String> DESCRIPTION = DEF.string(
      "description", "description", UnitOfMeasure::description, UnitOfMeasure::setDescription)
      .required().maxLength(255);

  /**
   * The decimals a quantity in this unit may have (§33.17): 0 for a piece or
   * a bundle, 2 for a board foot, 3 for a kilogram. Document lines refuse
   * more (TOO_MANY_DECIMALS). 0 when a create leaves it out.
   */
  public static final Field<UnitOfMeasure, Long> DECIMALS = DEF.integer(
      "decimals", "decimals", UnitOfMeasure::decimals, UnitOfMeasure::setDecimals)
      .min("0").max("4");

  public static final Field<UnitOfMeasure, Boolean> IS_ENABLED = DEF.enabled(
      UnitOfMeasure::isEnabled, UnitOfMeasure::setEnabled);

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    DECIMALS.defaultValue(0L);
    DEF.subtitleField(DESCRIPTION).listColumns(CODE, DESCRIPTION, DECIMALS, IS_ENABLED).defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String description;
  private Long decimals;
  private boolean enabled = true;

  public String code() {
    return code;
  }

  public void setCode(String code) {
    this.code = code;
  }

  public String description() {
    return description;
  }

  public void setDescription(String description) {
    this.description = description;
  }

  public Long decimals() {
    return decimals;
  }

  public void setDecimals(Long decimals) {
    this.decimals = decimals;
  }

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }
}
