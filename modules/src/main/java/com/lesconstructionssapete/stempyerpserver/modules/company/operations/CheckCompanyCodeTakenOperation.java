package com.lesconstructionssapete.stempyerpserver.modules.company.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether a company already has this code. Input: the code. */
public class CheckCompanyCodeTakenOperation implements Operation<String, Boolean> {

  private final CompanyRepository companies;

  public CheckCompanyCodeTakenOperation(CompanyRepository companies) {
    this.companies = companies;
  }

  @Override
  public Boolean execute(UnitOfWork uow, String code) {
    return companies.codeTaken(uow, code);
  }
}
