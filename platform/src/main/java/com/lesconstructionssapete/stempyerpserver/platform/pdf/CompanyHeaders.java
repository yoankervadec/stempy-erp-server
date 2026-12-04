package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What a printed page says about its company (docs/ARCHITECTURE.md §29): its
 * name, and later its logo and print settings (§29.4). Published by the
 * company module; without it, pages print without a company.
 */
public interface CompanyHeaders {

  /** @param logo null until the company has one */
  record Header(String name, PdfPages.Logo logo) {
  }

  /** The company's header; empty for an unknown company. */
  Optional<Header> find(UnitOfWork uow, long companyId);
}
