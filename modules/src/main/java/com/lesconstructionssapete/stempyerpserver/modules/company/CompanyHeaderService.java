package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindLogoOperation;
import com.lesconstructionssapete.stempyerpserver.modules.company.operations.FindPrintSettingsOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;

/**
 * The platform's CompanyHeaders (docs/ARCHITECTURE.md §29): what printed pages
 * say about the company, from its print settings (V24): its legal name (else
 * its description, else its code), address, phone, email, GST/QST numbers and
 * logo. Runs in the caller's transaction.
 */
public class CompanyHeaderService implements CompanyHeaders {

  private final FindPrintSettingsOperation findSettings;
  private final FindLogoOperation findLogo;

  public CompanyHeaderService(FindPrintSettingsOperation findSettings, FindLogoOperation findLogo) {
    this.findSettings = findSettings;
    this.findLogo = findLogo;
  }

  @Override
  public Optional<Header> find(UnitOfWork uow, long companyId) {
    return findSettings.execute(uow, companyId).map(s -> new Header(s.name(),
        findLogo.execute(uow, companyId)
            .map(l -> new PdfPages.Logo(l.contentType().equals("image/png") ? "logo.png" : "logo.jpg", l.image()))
            .orElse(null),
        s.addressLines(), s.phone(), s.email(), s.gstNumber(), s.qstNumber()));
  }
}
