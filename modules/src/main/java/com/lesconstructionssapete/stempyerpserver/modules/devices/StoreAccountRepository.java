package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi.StoreAccountInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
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

  /** The site of the user's enabled live store account in each company, by company: across companies, as a sign-in is. */
  public Map<Long, Long> sitesByCompany(UnitOfWork uow, long userId) {
    Map<Long, Long> out = new HashMap<>();
    Jdbc.queryList(uow, """
        SELECT company_id, site_id FROM pos_store_accounts
        WHERE user_id = ? AND is_enabled AND deleted_at IS NULL""",
        rs -> Map.entry(rs.getLong(1), rs.getLong(2)), userId)
        .forEach(e -> out.put(e.getKey(), e.getValue()));
    return out;
  }
}
