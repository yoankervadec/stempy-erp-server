package com.lesconstructionssapete.stempyerpserver.modules.company.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's name on printed pages (its description, else its code); empty for an unknown company. */
public class FindPrintNameOperation implements Operation<Long, Optional<String>> {

  private final CompanyRepository companies;

  public FindPrintNameOperation(CompanyRepository companies) {
    this.companies = companies;
  }

  @Override
  public Optional<String> execute(UnitOfWork uow, Long companyId) {
    return companies.findPrintName(uow, companyId);
  }
}
