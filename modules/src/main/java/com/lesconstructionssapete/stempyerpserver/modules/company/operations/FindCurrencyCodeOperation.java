package com.lesconstructionssapete.stempyerpserver.modules.company.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The code of a live currency of the company; empty if there is none. */
public class FindCurrencyCodeOperation implements Operation<FindCurrencyCodeOperation.Input, Optional<String>> {

  public record Input(long companyId, long currencyId) {
  }

  private final CompanyRepository companies;

  public FindCurrencyCodeOperation(CompanyRepository companies) {
    this.companies = companies;
  }

  @Override
  public Optional<String> execute(UnitOfWork uow, Input in) {
    return companies.findCurrencyCode(uow, in.companyId(), in.currencyId());
  }
}
