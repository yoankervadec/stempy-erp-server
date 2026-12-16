package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.math.BigDecimal;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * What an employee may do in the POS (docs/ARCHITECTURE.md §37.2): a named set
 * of POS permissions (pos.*), each company's own. An employee holds at most
 * one. Not a user role: user roles grant back-office permissions only, POS
 * roles POS ones only. The permissions are rows of pos_role_permissions,
 * written by PosRoleService, not fields of this entity.
 *
 * Its limits say what its employees may take off a price at the till
 * (§32.7, §33.15 step 4f), as a user role's discount limits do in the back
 * office: what is above them needs an approval. A role with allPermissions
 * has every limit.
 *
 * The generic routes only read it; writes are PosRoleService's. Disabled,
 * never deleted: a disabled POS role gives nothing.
 */
public class PosRole extends StandardEntity {

  /** As a user role's: CASHIER, SALES_PERSON. */
  static final String CODE_PATTERN = "[A-Z][A-Z0-9_]{0,49}";

  public static final EntityDefinition<PosRole> DEF = Entities.define("posRole", "pos_roles", PosRole::new);

  public static final Field<PosRole, String> CODE = DEF.string("code", "code", r -> r.code, (r, v) -> r.code = v)
      .required().unique().immutable().maxLength(50).pattern(CODE_PATTERN);
  public static final Field<PosRole, String> NAME = DEF.string("name", "name", r -> r.name, (r, v) -> r.name = v)
      .required().maxLength(255);
  /** Every POS permission the code declares, including those added by later releases. */
  public static final Field<PosRole, Boolean> ALL_PERMISSIONS = DEF.bool("allPermissions", "all_permissions",
      r -> r.allPermissions, (r, v) -> r.allPermissions = v);
  /** A line's discount, in percent of its quantity x unit price. */
  public static final Field<PosRole, BigDecimal> MAX_LINE_DISCOUNT_PERCENT = DEF.percent("maxLineDiscountPercent",
      "max_line_discount_percent", r -> r.maxLineDiscountPercent, (r, v) -> r.maxLineDiscountPercent = v);
  /** The cart's discount, in percent of the lines' amounts after their own discounts. */
  public static final Field<PosRole, BigDecimal> MAX_DOCUMENT_DISCOUNT_PERCENT = DEF.percent(
      "maxDocumentDiscountPercent", "max_document_discount_percent", r -> r.maxDocumentDiscountPercent,
      (r, v) -> r.maxDocumentDiscountPercent = v);
  public static final Field<PosRole, Boolean> MAY_OVERRIDE_PRICE = DEF.bool("mayOverridePrice",
      "may_override_price", r -> r.mayOverridePrice, (r, v) -> r.mayOverridePrice = v);
  /** How far below the list price an override may go; above it is always allowed with mayOverridePrice. */
  public static final Field<PosRole, BigDecimal> MAX_PRICE_OVERRIDE_PERCENT = DEF.percent(
      "maxPriceOverridePercent", "max_price_override_percent", r -> r.maxPriceOverridePercent,
      (r, v) -> r.maxPriceOverridePercent = v);
  public static final Field<PosRole, Boolean> MAY_SELL_BELOW_COST = DEF.bool("maySellBelowCost",
      "may_sell_below_cost", r -> r.maySellBelowCost, (r, v) -> r.maySellBelowCost = v);
  public static final Field<PosRole, Boolean> IS_ENABLED = DEF.enabled(r -> r.isEnabled,
      (r, v) -> r.isEnabled = v);

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    ALL_PERMISSIONS.defaultValue(false);
    for (Field<PosRole, BigDecimal> f : List.of(MAX_LINE_DISCOUNT_PERCENT, MAX_DOCUMENT_DISCOUNT_PERCENT,
        MAX_PRICE_OVERRIDE_PERCENT)) {
      f.min("0").max("100").scale(2).defaultValue(BigDecimal.ZERO);
    }
    MAY_OVERRIDE_PRICE.defaultValue(false);
    MAY_SELL_BELOW_COST.defaultValue(false);
    DEF.subtitleField(NAME).listColumns(CODE, NAME, ALL_PERMISSIONS, IS_ENABLED).defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private boolean allPermissions;
  private BigDecimal maxLineDiscountPercent;
  private BigDecimal maxDocumentDiscountPercent;
  private boolean mayOverridePrice;
  private BigDecimal maxPriceOverridePercent;
  private boolean maySellBelowCost;
  private boolean isEnabled = true;
}
