package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.users.Role;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * What a role may take off a price (discount_limits, docs/ARCHITECTURE.md
 * §32.7): install-wide, as roles are, at most one per role. A user's limit is
 * the highest of their enabled roles in the company (PricingApi.limits); a
 * role without a row gives no discount at all, and a role that gives every
 * permission (allPermissions) gives every limit too.
 */
public final class DiscountLimit extends StandardEntity {

  public static final EntityDefinition<DiscountLimit> DEF = Entities.defineWithoutCompany("discountLimit",
      "discount_limits", DiscountLimit::new);

  public static final Field<DiscountLimit, Long> ROLE_ID = DEF.integer("roleId", "role_id", d -> d.roleId,
      (d, v) -> d.roleId = v).required().unique().immutable();
  public static final Field<DiscountLimit, BigDecimal> MAX_LINE_DISCOUNT_PERCENT = DEF.decimal(
      "maxLineDiscountPercent", "max_line_discount_percent", d -> d.maxLineDiscountPercent,
      (d, v) -> d.maxLineDiscountPercent = v);
  public static final Field<DiscountLimit, BigDecimal> MAX_DOCUMENT_DISCOUNT_PERCENT = DEF.decimal(
      "maxDocumentDiscountPercent", "max_document_discount_percent", d -> d.maxDocumentDiscountPercent,
      (d, v) -> d.maxDocumentDiscountPercent = v);
  public static final Field<DiscountLimit, Boolean> MAY_OVERRIDE_PRICE = DEF.bool("mayOverridePrice",
      "may_override_price", d -> d.mayOverridePrice, (d, v) -> d.mayOverridePrice = v);
  /** How far below the list price an override may go; above it is always allowed with mayOverridePrice. */
  public static final Field<DiscountLimit, BigDecimal> MAX_PRICE_OVERRIDE_PERCENT = DEF.decimal(
      "maxPriceOverridePercent", "max_price_override_percent", d -> d.maxPriceOverridePercent,
      (d, v) -> d.maxPriceOverridePercent = v);
  public static final Field<DiscountLimit, Boolean> MAY_SELL_BELOW_COST = DEF.bool("maySellBelowCost",
      "may_sell_below_cost", d -> d.maySellBelowCost, (d, v) -> d.maySellBelowCost = v);
  /** For the POS (§33.10): selling at a past price. */
  public static final Field<DiscountLimit, Boolean> MAY_USE_HISTORICAL_PRICE = DEF.bool("mayUseHistoricalPrice",
      "may_use_historical_price", d -> d.mayUseHistoricalPrice, (d, v) -> d.mayUseHistoricalPrice = v);
  /** For the POS (§33.10): refunding a later price drop. */
  public static final Field<DiscountLimit, Boolean> MAY_ADJUST_PRICE = DEF.bool("mayAdjustPrice",
      "may_adjust_price", d -> d.mayAdjustPrice, (d, v) -> d.mayAdjustPrice = v);

  public static final Relation<DiscountLimit, Role> ROLE_REL = DEF.manyToOne("role", () -> Role.DEF, "role_id");

  public static final Field<DiscountLimit, Boolean> IS_ENABLED = DEF.enabled(
      d -> d.isEnabled, (d, x) -> d.isEnabled = x);

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    for (Field<DiscountLimit, BigDecimal> f : List.of(MAX_LINE_DISCOUNT_PERCENT, MAX_DOCUMENT_DISCOUNT_PERCENT,
        MAX_PRICE_OVERRIDE_PERCENT)) {
      f.min("0").max("100").scale(2).defaultValue(BigDecimal.ZERO);
    }
    for (Field<DiscountLimit, Boolean> f : List.of(MAY_OVERRIDE_PRICE, MAY_SELL_BELOW_COST,
        MAY_USE_HISTORICAL_PRICE, MAY_ADJUST_PRICE)) {
      f.defaultValue(false);
    }
    DEF.titleField(ROLE_ID).listColumns(ROLE_ID, MAX_LINE_DISCOUNT_PERCENT, MAX_DOCUMENT_DISCOUNT_PERCENT,
        MAY_OVERRIDE_PRICE, MAX_PRICE_OVERRIDE_PERCENT, MAY_SELL_BELOW_COST, IS_ENABLED)
        .defaultSort(SortKey.asc(ROLE_ID));
  }

  private Long roleId;
  private BigDecimal maxLineDiscountPercent;
  private BigDecimal maxDocumentDiscountPercent;
  private Boolean mayOverridePrice;
  private BigDecimal maxPriceOverridePercent;
  private Boolean maySellBelowCost;
  private Boolean mayUseHistoricalPrice;
  private Boolean mayAdjustPrice;
  private Boolean isEnabled;
}
