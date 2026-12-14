package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The reads the POS setup's rules need (docs/ARCHITECTURE.md §33.2). */
public class PosSetupRepository {

  /** The id of the company's live POS setup; empty if it has none. */
  public Optional<Long> findSetupId(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, "SELECT id FROM pos_setup WHERE company_id = ? AND deleted_at IS NULL",
        rs -> rs.getLong(1), companyId);
  }

  /** The site of a live store of the company; empty if there is no such store. */
  public Optional<Long> storeSiteId(UnitOfWork uow, long companyId, long storeId) {
    return Jdbc.queryFirst(uow, "SELECT site_id FROM pos_stores WHERE company_id = ? AND id = ? AND deleted_at IS NULL",
        rs -> rs.getLong(1), companyId, storeId);
  }

  /** Whether a live store of the company sells to this customer as its walk-in customer. */
  public boolean isWalkInCustomer(UnitOfWork uow, long companyId, long customerId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM pos_stores WHERE company_id = ? AND walk_in_customer_id = ? AND deleted_at IS NULL LIMIT 1""",
        rs -> true, companyId, customerId).isPresent();
  }
}
