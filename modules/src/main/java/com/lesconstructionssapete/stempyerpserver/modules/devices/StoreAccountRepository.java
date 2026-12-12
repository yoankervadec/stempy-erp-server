package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi.StoreAccountInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Store accounts as other modules read them (§36.6); the generic routes write them. No rules. */
public class StoreAccountRepository {

  /** The company's live store account of this user, enabled or not. */
  public Optional<StoreAccountInfo> ofUser(UnitOfWork uow, long companyId, long userId) {
    return Jdbc.queryFirst(uow, """
        SELECT id, site_id, is_enabled FROM pos_store_accounts
        WHERE company_id = ? AND user_id = ? AND deleted_at IS NULL""",
        rs -> new StoreAccountInfo(rs.getLong("id"), rs.getLong("site_id"), rs.getBoolean("is_enabled")),
        companyId, userId);
  }
}
