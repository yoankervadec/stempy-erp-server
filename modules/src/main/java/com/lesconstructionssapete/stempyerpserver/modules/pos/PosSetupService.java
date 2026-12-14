package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindPosSetupIdOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The POS setup's rules (docs/ARCHITECTURE.md §33.2): one live setup per
 * company (409 POS_SETUP_EXISTS); every account named takes postings
 * (PosAccounts).
 */
public class PosSetupService implements RecordRules {

  private static final List<String> ACCOUNTS = List.of(PosSetup.SAFE_ACCOUNT_ID.name(),
      PosSetup.OVER_SHORT_ACCOUNT_ID.name(), PosSetup.ROUNDING_ACCOUNT_ID.name(),
      PosSetup.DEPOSITS_ACCOUNT_ID.name());

  private final GeneralLedgerApi generalLedger;
  private final FindPosSetupIdOperation findSetup;

  public PosSetupService(GeneralLedgerApi generalLedger, FindPosSetupIdOperation findSetup) {
    this.generalLedger = generalLedger;
    this.findSetup = findSetup;
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    if (record.get("id") == null && findSetup.execute(uow, rc.companyId()).isPresent()) {
      throw new ConflictException("POS_SETUP_EXISTS", "The company already has a POS setup: change it instead");
    }
    ACCOUNTS.forEach(f -> PosAccounts.checkPostable(generalLedger, uow, rc.companyId(), record, f, v));
  }
}
