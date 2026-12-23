package com.lesconstructionssapete.stempyerpserver.modules.company.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The working company with this code, if any. Input: the code. */
public class FindCompanyIdByCodeOperation implements Operation<String, Optional<Long>> {

  private final CompanyRepository companies;

  public FindCompanyIdByCodeOperation(CompanyRepository companies) {
    this.companies = companies;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, String code) {
    return companies.companyIdByCode(uow, code);
  }
}
