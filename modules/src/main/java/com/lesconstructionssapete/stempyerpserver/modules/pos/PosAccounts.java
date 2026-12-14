package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;

/**
 * The check of an account the POS posts to: it takes postings, not a heading
 * (HEADING_ACCOUNT), enabled (ACCOUNT_DISABLED). An unknown id is
 * INVALID_REFERENCE, from the generic checks.
 */
final class PosAccounts {

  private PosAccounts() {
  }

  static void checkPostable(GeneralLedgerApi gl, UnitOfWork uow, long companyId, Map<String, Object> record,
      String field, Validation v) {
    if (record.get(field) instanceof Long id) {
      checkPostable(gl, uow, companyId, field, id, false, v);
    }
  }

  /**
   * The same checks on one account id; mustExist: an unknown one is
   * INVALID_REFERENCE (a generic write's foreign key checks it otherwise).
   */
  static void checkPostable(GeneralLedgerApi gl, UnitOfWork uow, long companyId, String field, long id,
      boolean mustExist, Validation v) {
    var account = gl.account(uow, companyId, id);
    if (account.isEmpty() && mustExist) {
      v.add(field, "INVALID_REFERENCE", "no such account");
    }
    account.ifPresent(a -> {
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
