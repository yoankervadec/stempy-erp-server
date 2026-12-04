package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What a printed page says about its company (docs/ARCHITECTURE.md §29): its
 * name and logo on every page, its address, contacts and tax numbers on
 * documents (§29.4). Published by the company module; without it, pages print
 * without a company.
 */
public interface CompanyHeaders {

  /**
   * @param name         the legal name (else the description, else the code)
   * @param logo         null until the company has one
   * @param addressLines as printed: street lines, then "city province postal code" (and the country
   *                     outside Canada); empty without an address
   * @param phone        null when not given; likewise email and the tax numbers
   */
  record Header(String name, PdfPages.Logo logo, List<String> addressLines, String phone, String email,
      String gstNumber, String qstNumber) {

    public Header {
      addressLines = addressLines == null ? List.of() : List.copyOf(addressLines);
    }

    /** Only a name and a logo (tests, a company without print settings). */
    public Header(String name, PdfPages.Logo logo) {
      this(name, logo, List.of(), null, null, null, null);
    }
  }

  /** The company's header; empty for an unknown company. */
  Optional<Header> find(UnitOfWork uow, long companyId);
}
