package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What the sales module reads beyond the generic routes. No rules. */
public class SalesRepository {

  /** The company's live setup, if it has one. */
  public Optional<Long> findSetupId(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, "SELECT id FROM sales_setup WHERE company_id = ? AND deleted_at IS NULL",
        rs -> rs.getLong(1), companyId);
  }
}
