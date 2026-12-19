package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;

/**
 * What the tax admin rules ask the database (docs/ARCHITECTURE.md §19.6),
 * beyond the generic writes: whether a row is still used, and a
 * jurisdiction's parent. Live rows only.
 */
public class TaxAdminRepository {

  /** Whether a live line of a live group holds the rate. */
  public boolean rateInUse(UnitOfWork uow, long companyId, long rateId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM tax_group_lines l
        JOIN tax_groups g ON g.id = l.tax_group_id AND g.deleted_at IS NULL
        WHERE l.company_id = ? AND l.tax_rate_id = ? AND l.deleted_at IS NULL
        LIMIT 1""", rs -> true, companyId, rateId).isPresent();
  }

  /** Whether a live rule names the group. */
  public boolean groupInUse(UnitOfWork uow, long companyId, long groupId) {
    return Select.from(TaxRule.DEF).where(TaxRule.TAX_GROUP_ID.eq(groupId)).exists(uow, companyId);
  }

  /** The jurisdiction's parent; empty for a top one (or an unknown id). */
  public Optional<Long> jurisdictionParent(UnitOfWork uow, long companyId, long jurisdictionId) {
    return Select.from(TaxJurisdiction.DEF).where(TaxJurisdiction.DEF.id().eq(jurisdictionId))
        .first(uow, companyId, TaxJurisdiction.PARENT_ID);
  }
}
