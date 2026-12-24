package com.lesconstructionssapete.stempyerpserver.modules.devices;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Site;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A store account (docs/ARCHITECTURE.md §36.6, §37): a user account that
 * belongs to one store of the company. It signs in with its password on the
 * store's computers, and employees open POS sessions under it, on a workstation
 * of the same store. One per user in a company (StoreAccountRules: an active
 * member, a STORE site).
 *
 * <p>
 * Here rather than on the membership: users comes first among the modules and
 * can't check a site.
 */
public final class StoreAccount extends StandardEntity {

  public static final EntityDefinition<StoreAccount> DEF = Entities.define("storeAccount", "pos_store_accounts",
      StoreAccount::new);

  public static final Field<StoreAccount, Long> USER_ID = DEF.integer("userId", "user_id", a -> a.userId,
      (a, v) -> a.userId = v).required().unique();
  /** A STORE site. */
  public static final Field<StoreAccount, Long> SITE_ID = DEF.integer("siteId", "site_id", a -> a.siteId,
      (a, v) -> a.siteId = v).required();
  public static final Field<StoreAccount, Boolean> IS_ENABLED = DEF.enabled(a -> a.isEnabled,
      (a, v) -> a.isEnabled = v);

  public static final Relation<StoreAccount, User> USER_REL = DEF.manyToOne("user", () -> User.DEF, "user_id");
  public static final Relation<StoreAccount, Site> SITE_REL = DEF.manyToOne("site", () -> Site.DEF, "site_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    DEF.titleField(USER_ID).subtitleField(SITE_ID).listColumns(USER_ID, SITE_ID, IS_ENABLED).defaultSort(SortKey.asc(USER_ID));
  }

  private Long userId;
  private Long siteId;
  private Boolean isEnabled;
}
