package com.lesconstructionssapete.stempyerpserver.modules.sales;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * Who a sale is allocated to, for sales figures and commissions
 * (sales_staff, docs/ARCHITECTURE.md §33.11): usually a user (at most one
 * record per user), but an outside rep may not be one. Their commission plan
 * says what they earn; none earns nothing, and their sales still count.
 */
public final class SalesStaff extends StandardEntity {

  public static final EntityDefinition<SalesStaff> DEF = Entities.define("salesStaff", "sales_staff",
      SalesStaff::new);

  /** Typed or scanned at the register (a badge): upper-case letters, digits, '_' and '-'. */
  public static final Field<SalesStaff, String> CODE = DEF.string("code", "code", s -> s.code, (s, v) -> s.code = v)
      .required().unique().immutable().maxLength(20).pattern("[A-Z0-9][A-Z0-9_-]{0,19}");
  public static final Field<SalesStaff, String> NAME = DEF.string("name", "name", s -> s.name, (s, v) -> s.name = v)
      .required().maxLength(255);
  public static final Field<SalesStaff, Long> USER_ID = DEF.integer("userId", "user_id", s -> s.userId,
      (s, v) -> s.userId = v).unique();
  public static final Field<SalesStaff, Long> COMMISSION_PLAN_ID = DEF.integer("commissionPlanId",
      "commission_plan_id", s -> s.commissionPlanId, (s, v) -> s.commissionPlanId = v);
  public static final Field<SalesStaff, Boolean> IS_ENABLED = DEF.bool("isEnabled", "is_enabled", s -> s.isEnabled,
      (s, v) -> s.isEnabled = v);

  public static final Relation<SalesStaff, User> USER_REL = DEF.manyToOne("user", () -> User.DEF, "user_id");
  public static final Relation<SalesStaff, CommissionPlan> COMMISSION_PLAN_REL = DEF.manyToOne("commissionPlan",
      () -> CommissionPlan.DEF, "commission_plan_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    IS_ENABLED.defaultValue(true);
    DEF.subtitleField(NAME).listColumns(CODE, NAME, USER_ID, COMMISSION_PLAN_ID, IS_ENABLED)
        .defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private Long userId;
  private Long commissionPlanId;
  private Boolean isEnabled;
}
