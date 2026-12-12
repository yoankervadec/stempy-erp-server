package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The rules of a store account the fields can't express (§36.6): its site is
 * a store ({@code siteId: NOT_A_STORE}), and while it is enabled its user may
 * work in the company: an enabled account with an enabled membership
 * ({@code userId: NOT_AN_ACTIVE_MEMBER}). One per user in a company is the
 * field's unique key ({@code userId: ALREADY_EXISTS}).
 */
class StoreAccountRules implements RecordRules {

  private final UsersApi users;
  private final InventoryApi inventory;

  StoreAccountRules(UsersApi users, InventoryApi inventory) {
    this.users = users;
    this.inventory = inventory;
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    if (record.get(StoreAccount.SITE_ID.name()) instanceof Long site) {
      StoreSites.requireStore(v, StoreAccount.SITE_ID.name(), inventory.sites(uow, rc.companyId(), Set.of(site)).get(site));
    }
    boolean enabled = !Boolean.FALSE.equals(record.get(StoreAccount.IS_ENABLED.name()));
    if (enabled && record.get(StoreAccount.USER_ID.name()) instanceof Long user
        && !users.isActiveMember(uow, rc.companyId(), user)) {
      v.add(StoreAccount.USER_ID.name(), "NOT_AN_ACTIVE_MEMBER",
          "has no enabled access to this company: give the account access first");
    }
  }
}
