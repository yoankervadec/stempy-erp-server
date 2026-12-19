package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi.StoreAccountInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;

/** Store accounts as other modules read them (§36.6); the generic routes write them. No rules. */
public class StoreAccountRepository {

  /** The company's live store account of this user, enabled or not. */
  public Optional<StoreAccountInfo> ofUser(UnitOfWork uow, long companyId, long userId) {
    return Select.from(StoreAccount.DEF).where(StoreAccount.USER_ID.eq(userId)).first(uow, companyId)
        .map(a -> new StoreAccountInfo(a.id(), StoreAccount.SITE_ID.get(a),
            Boolean.TRUE.equals(StoreAccount.IS_ENABLED.get(a))));
  }
}
