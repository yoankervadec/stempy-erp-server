package com.lesconstructionssapete.stempyerpserver.modules.sales;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.Account;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ProductCategory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A line of the sales setup (docs/ARCHITECTURE.md §28.6): the revenue account
 * of one product category, in place of the setup's default. Once per category.
 */
public final class SalesCategoryAccount extends StandardEntity {

  public static final EntityDefinition<SalesCategoryAccount> DEF = Entities.define("salesCategoryAccount",
      "sales_category_accounts", SalesCategoryAccount::new);

  public static final Field<SalesCategoryAccount, Long> SETUP_ID = DEF.integer("setupId", "setup_id",
      a -> a.setupId, (a, v) -> a.setupId = v).required().immutable();
  public static final Field<SalesCategoryAccount, Long> PRODUCT_CATEGORY_ID = DEF.integer("productCategoryId",
      "product_category_id", a -> a.productCategoryId, (a, v) -> a.productCategoryId = v).required();
  public static final Field<SalesCategoryAccount, Long> REVENUE_ACCOUNT_ID = DEF.integer("revenueAccountId",
      "revenue_account_id", a -> a.revenueAccountId, (a, v) -> a.revenueAccountId = v).required();

  public static final Field<SalesCategoryAccount, Boolean> IS_ENABLED = DEF.enabled(
      a -> a.isEnabled, (a, x) -> a.isEnabled = x);

  public static final Relation<SalesCategoryAccount, SalesSetup> SETUP_REL = DEF.manyToOne("setup",
      () -> SalesSetup.DEF, "setup_id");
  public static final Relation<SalesCategoryAccount, ProductCategory> PRODUCT_CATEGORY_REL = DEF.manyToOne(
      "productCategory", () -> ProductCategory.DEF, "product_category_id");
  public static final Relation<SalesCategoryAccount, Account> REVENUE_ACCOUNT_REL = DEF.manyToOne("revenueAccount",
      () -> Account.DEF, "revenue_account_id");

  static {
    DEF.listColumns(PRODUCT_CATEGORY_ID, REVENUE_ACCOUNT_ID, IS_ENABLED);
  }

  private Long setupId;
  private Long productCategoryId;
  private Long revenueAccountId;
  private Boolean isEnabled;
}
