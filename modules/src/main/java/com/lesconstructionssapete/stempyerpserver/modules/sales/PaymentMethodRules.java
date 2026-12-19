package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A payment method's rules (docs/ARCHITECTURE.md §33.15 step 7): its account
 * takes postings, not a heading (HEADING_ACCOUNT), enabled
 * (ACCOUNT_DISABLED). An unknown id is INVALID_REFERENCE, from the generic
 * checks.
 */
class PaymentMethodRules implements RecordRules {

  private final GeneralLedgerApi generalLedger;

  PaymentMethodRules(GeneralLedgerApi generalLedger) {
    this.generalLedger = generalLedger;
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    String field = PaymentMethod.GL_ACCOUNT_ID.name();
    if (record.get(field) instanceof Long id) {
      generalLedger.account(uow, rc.companyId(), id).ifPresent(a -> {
        if (a.isHeading()) {
          v.add(field, "HEADING_ACCOUNT", "account " + a.accountNo() + " is a heading: it takes no postings",
              Validation.params("accountNo", a.accountNo()));
        } else if (!a.isEnabled()) {
          v.add(field, "ACCOUNT_DISABLED", "account " + a.accountNo() + " is disabled",
              Validation.params("accountNo", a.accountNo()));
        }
      });
    }
  }
}
