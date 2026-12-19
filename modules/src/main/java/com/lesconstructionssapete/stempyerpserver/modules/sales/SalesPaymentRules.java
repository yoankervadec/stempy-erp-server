package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A back-office payment's rules (docs/ARCHITECTURE.md §33.15 step 7): posted
 * as it is created, so a payment is locked whole and never deleted; a new
 * one is dated the work date.
 */
class SalesPaymentRules implements RecordRules {

  @Override
  public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return Set.of("*");
  }

  @Override
  public boolean canUpdate(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return false;
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return false;
  }

  @Override
  public Map<String, Object> defaults(UnitOfWork uow, RequestContext rc) {
    return Map.of(SalesPayment.PAYMENT_DATE.name(), rc.workDate());
  }
}
