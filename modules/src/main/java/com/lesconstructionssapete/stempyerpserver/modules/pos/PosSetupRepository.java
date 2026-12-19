package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;

/** The reads the POS setup's rules need (docs/ARCHITECTURE.md §33.2). */
public class PosSetupRepository {

  /** The id of the company's live POS setup; empty if it has none. */
  public Optional<Long> findSetupId(UnitOfWork uow, long companyId) {
    return Select.from(PosSetup.DEF).first(uow, companyId, PosSetup.DEF.id());
  }

  /** The site of a live store of the company; empty if there is no such store. */
  public Optional<Long> storeSiteId(UnitOfWork uow, long companyId, long storeId) {
    return Select.from(PosStore.DEF).where(PosStore.DEF.id().eq(storeId)).first(uow, companyId, PosStore.SITE_ID);
  }

  /** Whether a live store of the company sells to this customer as its walk-in customer. */
  public boolean isWalkInCustomer(UnitOfWork uow, long companyId, long customerId) {
    return Select.from(PosStore.DEF).where(PosStore.WALK_IN_CUSTOMER_ID.eq(customerId)).exists(uow, companyId);
  }
}
