package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's default language: what a customer without a language of their own reads. */
public class FindCompanyLanguageOperation implements Operation<Long, Optional<String>> {

  private final CustomerLedgerRepository ledger;

  public FindCompanyLanguageOperation(CustomerLedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Optional<String> execute(UnitOfWork uow, Long companyId) {
    return ledger.companyLanguage(uow, companyId);
  }
}
