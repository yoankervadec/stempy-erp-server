package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindPrintNameOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;

/**
 * The platform's CompanyHeaders (docs/ARCHITECTURE.md §29): what printed pages
 * say about the company. Its name for now; the print settings and the logo
 * join with §29.6 step 6. Runs in the caller's transaction.
 */
public class CompanyHeaderService implements CompanyHeaders {

  private final FindPrintNameOperation findName;

  public CompanyHeaderService(FindPrintNameOperation findName) {
    this.findName = findName;
  }

  @Override
  public Optional<Header> find(UnitOfWork uow, long companyId) {
    return findName.execute(uow, companyId).map(name -> new Header(name, null));
  }
}
