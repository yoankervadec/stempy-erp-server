package com.lesconstructionssapete.stempyerpserver.modules.company.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository.SetupSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What a company's setup needs to know about it; empty when there is no such company. Input: its id. */
public class FindCompanySetupOperation implements Operation<Long, Optional<SetupSettings>> {

  private final CompanyRepository companies;

  public FindCompanySetupOperation(CompanyRepository companies) {
    this.companies = companies;
  }

  @Override
  public Optional<SetupSettings> execute(UnitOfWork uow, Long companyId) {
    return companies.findSetupSettings(uow, companyId);
  }
}
