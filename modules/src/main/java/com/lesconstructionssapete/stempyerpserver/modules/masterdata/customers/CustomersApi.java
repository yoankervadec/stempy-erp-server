package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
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

  /** The live customers of the company among {@code customerIds}, by id; those not found are left out. */
  Map<Long, CustomerInfo> customers(UnitOfWork uow, long companyId, Collection<Long> customerIds);

  /**
   * The company's enabled customers {@code text} finds, at most {@code limit}
   * (the till's customer search, §33.15 step 9g): a number starting with it,
   * a name holding each of its words, or, when it is a phone number (3 digits
   * or more, spaces and punctuation aside), a phone holding its digits. The
   * customer with exactly that number first, then by name.
   */
  List<CustomerMatch> search(UnitOfWork uow, long companyId, String text, int limit);

  /** A customer a search found; phone and city null when none was typed. */
  record CustomerMatch(long id, String customerNo, String name, String phone, String city) {
  }

  /**
   * As {@link #customer}, the customer's row locked until the caller's transaction ends:
   * what reads and then raises a customer's balance (a credit check, §33.15
   * step 7) runs one at a time per customer.
   */
  Optional<CustomerInfo> lock(UnitOfWork uow, long companyId, long customerId);

  /**
   * For a later module whose documents point at customers (sales invoices):
   * a customer such a check finds in use can't be deleted (409
   * RECORD_LOCKED, and {@code _meta.can.delete} false). Call it while the
   * server starts (registerServices), never per request.
   */
  void addUsageCheck(UsageCheck check);

  /** Whether something of the registering module points at the customer, in the caller's transaction. */
  @FunctionalInterface
  interface UsageCheck {
    boolean isUsed(UnitOfWork uow, long companyId, long customerId);
  }

  /**
   * @param provinceCode ISO 3166-2 without its country ("QC"), null outside Canada when none was typed
   * @param language     "fr", "en", or null for the company's default
   * @param creditLimit  in the base currency; null: no buying on account (§33.15 step 7)
   * @param paymentDays  net days; null: the company's default
   * @param taxExemption the exemption on file (§19.7); null: none
   */
  record CustomerInfo(long id, String customerNo, String name, String addressLine1, String addressLine2,
      String city, String provinceCode, String postalCode, String countryCode, long currencyId, String language,
      boolean isEnabled, BigDecimal creditLimit, Long paymentDays, TaxExemptionOnFile taxExemption) {

    /** The exemption on file when it holds on {@code date}. */
    public Optional<TaxExemptionOnFile> taxExemptionOn(LocalDate date) {
      return Optional.ofNullable(taxExemption).filter(e -> e.expires() == null || !e.expires().isBefore(date));
    }
  }

  /**
   * A customer's tax exemption on file.
   *
   * @param expires the last day it holds; null: no end
   */
  record TaxExemptionOnFile(String code, String number, LocalDate expires) {
  }
}
