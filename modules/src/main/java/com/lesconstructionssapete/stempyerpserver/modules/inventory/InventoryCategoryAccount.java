package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.Account;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ProductCategory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A line of the inventory setup (docs/ARCHITECTURE.md §30.9): one product
 * category's own accounts, each in place of the setup's (empty: the setup's).
 * Once per category.
 */
public final class InventoryCategoryAccount extends StandardEntity {

  public static final EntityDefinition<InventoryCategoryAccount> DEF = Entities.define("inventoryCategoryAccount",
      "inventory_category_accounts", InventoryCategoryAccount::new);

  public static final Field<InventoryCategoryAccount, Long> SETUP_ID = DEF.integer("setupId", "setup_id",
      a -> a.setupId, (a, v) -> a.setupId = v).required().immutable();
  public static final Field<InventoryCategoryAccount, Long> PRODUCT_CATEGORY_ID = DEF.integer("productCategoryId",
      "product_category_id", a -> a.productCategoryId, (a, v) -> a.productCategoryId = v).required();
  public static final Field<InventoryCategoryAccount, Long> INVENTORY_ACCOUNT_ID = DEF.integer(
      "inventoryAccountId", "inventory_account_id", a -> a.inventoryAccountId, (a, v) -> a.inventoryAccountId = v);
  public static final Field<InventoryCategoryAccount, Long> COGS_ACCOUNT_ID = DEF.integer("cogsAccountId",
      "cogs_account_id", a -> a.cogsAccountId, (a, v) -> a.cogsAccountId = v);
  public static final Field<InventoryCategoryAccount, Long> ADJUSTMENT_ACCOUNT_ID = DEF.integer(
      "adjustmentAccountId", "adjustment_account_id", a -> a.adjustmentAccountId,
      (a, v) -> a.adjustmentAccountId = v);

  public static final Field<InventoryCategoryAccount, Boolean> IS_ENABLED = DEF.enabled(
      a -> a.isEnabled, (a, x) -> a.isEnabled = x);

  public static final Relation<InventoryCategoryAccount, InventorySetup> SETUP_REL = DEF.manyToOne("setup",
      () -> InventorySetup.DEF, "setup_id");
  public static final Relation<InventoryCategoryAccount, ProductCategory> PRODUCT_CATEGORY_REL = DEF.manyToOne(
      "productCategory", () -> ProductCategory.DEF, "product_category_id");
  public static final Relation<InventoryCategoryAccount, Account> INVENTORY_ACCOUNT_REL = DEF.manyToOne(
      "inventoryAccount", () -> Account.DEF, "inventory_account_id");
  public static final Relation<InventoryCategoryAccount, Account> COGS_ACCOUNT_REL = DEF.manyToOne("cogsAccount",
      () -> Account.DEF, "cogs_account_id");
  public static final Relation<InventoryCategoryAccount, Account> ADJUSTMENT_ACCOUNT_REL = DEF.manyToOne(
      "adjustmentAccount", () -> Account.DEF, "adjustment_account_id");

  static {
    DEF.listColumns(PRODUCT_CATEGORY_ID, INVENTORY_ACCOUNT_ID, COGS_ACCOUNT_ID, ADJUSTMENT_ACCOUNT_ID, IS_ENABLED);
  }

  private Long setupId;
  private Long productCategoryId;
  private Long inventoryAccountId;
  private Long cogsAccountId;
  private Long adjustmentAccountId;
  private Boolean isEnabled;
}
