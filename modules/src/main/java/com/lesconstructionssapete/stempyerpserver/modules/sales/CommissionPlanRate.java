package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ProductCategory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A line of a commission plan (docs/ARCHITECTURE.md §33.11): the rate for one
 * product category or one product, one or the other, each once per plan.
 */
public final class CommissionPlanRate extends StandardEntity {

  public static final EntityDefinition<CommissionPlanRate> DEF = Entities.define("commissionPlanRate",
      "commission_plan_rates", CommissionPlanRate::new);

  public static final Field<CommissionPlanRate, Long> PLAN_ID = DEF.integer("planId", "plan_id", r -> r.planId,
      (r, v) -> r.planId = v).required().immutable();
  public static final Field<CommissionPlanRate, Long> PRODUCT_CATEGORY_ID = DEF.integer("productCategoryId",
      "product_category_id", r -> r.productCategoryId, (r, v) -> r.productCategoryId = v);
  public static final Field<CommissionPlanRate, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      r -> r.productId, (r, v) -> r.productId = v);
  public static final Field<CommissionPlanRate, BigDecimal> RATE_PERCENT = DEF.decimal("ratePercent",
      "rate_percent", r -> r.ratePercent, (r, v) -> r.ratePercent = v).required().scale(4).min("0").max("100")
      .percent();

  public static final Field<CommissionPlanRate, Boolean> IS_ENABLED = DEF.enabled(
      r -> r.isEnabled, (r, x) -> r.isEnabled = x);

  public static final Relation<CommissionPlanRate, CommissionPlan> PLAN_REL = DEF.manyToOne("plan",
      () -> CommissionPlan.DEF, "plan_id");
  public static final Relation<CommissionPlanRate, ProductCategory> PRODUCT_CATEGORY_REL = DEF.manyToOne(
      "productCategory", () -> ProductCategory.DEF, "product_category_id");
  public static final Relation<CommissionPlanRate, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");

  static {
    DEF.listColumns(PRODUCT_CATEGORY_ID, PRODUCT_ID, RATE_PERCENT, IS_ENABLED);
  }

  private Long planId;
  private Long productCategoryId;
  private Long productId;
  private BigDecimal ratePercent;
  private Boolean isEnabled;
}
