package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A reason code's account (docs/ARCHITECTURE.md §32.5, §33.15 step 9h): only
 * a paid in's or a paid out's reason has one (glAccountId:
 * REASON_TAKES_NO_ACCOUNT), and it takes postings (HEADING_ACCOUNT,
 * ACCOUNT_DISABLED). It may be left empty: the till refuses the reason until
 * it is set.
 */
class ReasonCodeRules implements RecordRules {

  private final GeneralLedgerApi generalLedger;

  ReasonCodeRules(GeneralLedgerApi generalLedger) {
    this.generalLedger = generalLedger;
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    String field = ReasonCode.GL_ACCOUNT_ID.name();
    if (!(record.get(field) instanceof Long accountId) || record.get(ReasonCode.KIND.name()) == null) {
      return;
    }
    String kind = String.valueOf(record.get(ReasonCode.KIND.name()));
    if (!kind.equals(ReasonKind.PAID_IN.name()) && !kind.equals(ReasonKind.PAID_OUT.name())) {
      v.add(field, "REASON_TAKES_NO_ACCOUNT", "only a paid in's or a paid out's reason has an account: leave it empty",
          Validation.params("kind", kind));
      return;
    }
    // an unknown id is INVALID_REFERENCE, from the generic checks
    generalLedger.account(uow, rc.companyId(), accountId).ifPresent(a -> {
      if (a.isHeading()) {
        v.add(field, "HEADING_ACCOUNT", "account " + a.accountNo() + " is a heading: it takes no postings",
            Validation.params("accountNo", a.accountNo()));
      }
      if (!a.isEnabled()) {
        v.add(field, "ACCOUNT_DISABLED", "account " + a.accountNo() + " is disabled",
            Validation.params("accountNo", a.accountNo()));
      }
    });
  }
}
