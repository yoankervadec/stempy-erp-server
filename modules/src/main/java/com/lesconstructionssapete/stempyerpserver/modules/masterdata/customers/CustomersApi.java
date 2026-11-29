package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Public API of the customers module, published in the ServiceRegistry: what
 * a document (a sales invoice, docs/ARCHITECTURE.md §28) needs of its
 * customer, read in the caller's transaction. No permission is checked: the
 * calling module checked its own.
 */
public interface CustomersApi {

  /** A live customer of the company; empty if there is none with this id. */
  Optional<CustomerInfo> customer(UnitOfWork uow, long companyId, long customerId);

  /**
   * @param provinceCode ISO 3166-2 without its country ("QC"), null outside Canada when none was typed
   * @param language     "fr", "en", or null for the company's default
   */
  record CustomerInfo(long id, String customerNo, String name, String addressLine1, String addressLine2,
      String city, String provinceCode, String postalCode, String countryCode, long currencyId, String language,
      boolean isEnabled) {
  }
}
