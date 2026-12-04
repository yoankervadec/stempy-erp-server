package com.lesconstructionssapete.stempyerpserver.modules.company.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's logo; empty without one. */
public class FindLogoOperation implements Operation<Long, Optional<CompanyRepository.StoredLogo>> {

  private final CompanyRepository companies;

  public FindLogoOperation(CompanyRepository companies) {
    this.companies = companies;
  }

  @Override
  public Optional<CompanyRepository.StoredLogo> execute(UnitOfWork uow, Long companyId) {
    return companies.findLogo(uow, companyId);
  }
}
