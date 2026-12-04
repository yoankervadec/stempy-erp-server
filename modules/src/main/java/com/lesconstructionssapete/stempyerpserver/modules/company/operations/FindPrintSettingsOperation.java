package com.lesconstructionssapete.stempyerpserver.modules.company.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What printed pages say about the company (V24); empty for an unknown company. */
public class FindPrintSettingsOperation implements Operation<Long, Optional<CompanyRepository.PrintSettings>> {

  private final CompanyRepository companies;

  public FindPrintSettingsOperation(CompanyRepository companies) {
    this.companies = companies;
  }

  @Override
  public Optional<CompanyRepository.PrintSettings> execute(UnitOfWork uow, Long companyId) {
    return companies.findPrintSettings(uow, companyId);
  }
}
