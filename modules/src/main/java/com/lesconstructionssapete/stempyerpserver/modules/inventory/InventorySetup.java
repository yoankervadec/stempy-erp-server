package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.Account;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A company's inventory setup (docs/ARCHITECTURE.md §30.9): the GL accounts
 * stock posts to, with overrides per product category as its lines
 * (categoryAccounts), and the negative stock policy of every location with
 * none of its own. One live row per company. Every account may stay empty
 * while the books are set up: posting names what is missing.
 */
public final class InventorySetup extends StandardEntity {

  public static final EntityDefinition<InventorySetup> DEF = Entities.define("inventorySetup", "inventory_setup",
      InventorySetup::new);

  public static final Field<InventorySetup, Long> INVENTORY_ACCOUNT_ID = DEF.integer("inventoryAccountId",
      "inventory_account_id", s -> s.inventoryAccountId, (s, v) -> s.inventoryAccountId = v);
  public static final Field<InventorySetup, Long> COGS_ACCOUNT_ID = DEF.integer("cogsAccountId",
      "cogs_account_id", s -> s.cogsAccountId, (s, v) -> s.cogsAccountId = v);
  public static final Field<InventorySetup, Long> ADJUSTMENT_ACCOUNT_ID = DEF.integer("adjustmentAccountId",
      "adjustment_account_id", s -> s.adjustmentAccountId, (s, v) -> s.adjustmentAccountId = v);
  public static final Field<InventorySetup, Long> OPENING_ACCOUNT_ID = DEF.integer("openingAccountId",
      "opening_account_id", s -> s.openingAccountId, (s, v) -> s.openingAccountId = v);
  public static final Field<InventorySetup, NegativeStockPolicy> NEGATIVE_POLICY = DEF.enumeration(
      "negativePolicy", "negative_policy", NegativeStockPolicy.class, s -> s.negativePolicy,
      (s, v) -> s.negativePolicy = v);

  public static final Relation<InventorySetup, Account> INVENTORY_ACCOUNT_REL = DEF.manyToOne("inventoryAccount",
      () -> Account.DEF, "inventory_account_id");
  public static final Relation<InventorySetup, Account> COGS_ACCOUNT_REL = DEF.manyToOne("cogsAccount",
      () -> Account.DEF, "cogs_account_id");
  public static final Relation<InventorySetup, Account> ADJUSTMENT_ACCOUNT_REL = DEF.manyToOne(
      "adjustmentAccount", () -> Account.DEF, "adjustment_account_id");
  public static final Relation<InventorySetup, Account> OPENING_ACCOUNT_REL = DEF.manyToOne("openingAccount",
      () -> Account.DEF, "opening_account_id");

  /** Accounts per product category. */
  public static final Relation<InventorySetup, InventoryCategoryAccount> CATEGORY_ACCOUNTS_REL = DEF.oneToMany(
      "categoryAccounts", () -> InventoryCategoryAccount.DEF, "setup_id");

  static {
    NEGATIVE_POLICY.defaultValue(NegativeStockPolicy.WARN);
  }

  private Long inventoryAccountId;
  private Long cogsAccountId;
  private Long adjustmentAccountId;
  private Long openingAccountId;
  private NegativeStockPolicy negativePolicy;
}
