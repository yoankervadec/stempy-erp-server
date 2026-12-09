package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * What sales staff earn on what they sell (commission_plans,
 * docs/ARCHITECTURE.md §33.11): a default rate, and as its lines (rates) a
 * rate per product category or per product. A line's rate is its product's,
 * else its category's, else the default. Changing a plan never changes what
 * was earned: each commission entry keeps its rate.
 */
public final class CommissionPlan extends StandardEntity {

  public static final EntityDefinition<CommissionPlan> DEF = Entities.define("commissionPlan", "commission_plans",
      CommissionPlan::new);

  public static final Field<CommissionPlan, String> CODE = DEF.string("code", "code", p -> p.code,
      (p, v) -> p.code = v).required().unique().immutable().maxLength(20).pattern("[A-Z0-9][A-Z0-9_-]{0,19}");
  public static final Field<CommissionPlan, String> NAME = DEF.string("name", "name", p -> p.name,
      (p, v) -> p.name = v).required().maxLength(255);
  public static final Field<CommissionPlan, CommissionBasis> BASIS = DEF.enumeration("basis", "basis",
      CommissionBasis.class, p -> p.basis, (p, v) -> p.basis = v);
  public static final Field<CommissionPlan, CommissionEarnedOn> EARNED_ON = DEF.enumeration("earnedOn",
      "earned_on", CommissionEarnedOn.class, p -> p.earnedOn, (p, v) -> p.earnedOn = v);
  public static final Field<CommissionPlan, BigDecimal> DEFAULT_RATE_PERCENT = DEF.decimal("defaultRatePercent",
      "default_rate_percent", p -> p.defaultRatePercent, (p, v) -> p.defaultRatePercent = v).scale(4).min("0")
      .max("100").percent();

  public static final Relation<CommissionPlan, CommissionPlanRate> RATES_REL = DEF.oneToMany("rates",
      () -> CommissionPlanRate.DEF, "plan_id");

  public static final Field<CommissionPlan, Boolean> IS_ENABLED = DEF.enabled(
      p -> p.isEnabled, (p, x) -> p.isEnabled = x);

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    BASIS.defaultValue(CommissionBasis.NET_SALES);
    EARNED_ON.defaultValue(CommissionEarnedOn.INVOICED);
    DEFAULT_RATE_PERCENT.defaultValue(BigDecimal.ZERO);
    DEF.subtitleField(NAME).listColumns(CODE, NAME, BASIS, DEFAULT_RATE_PERCENT, IS_ENABLED)
        .defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private CommissionBasis basis;
  private CommissionEarnedOn earnedOn;
  private BigDecimal defaultRatePercent;
  private Boolean isEnabled;
}
