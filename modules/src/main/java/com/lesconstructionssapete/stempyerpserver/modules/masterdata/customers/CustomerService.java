package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.common.AddressRules;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations.TakeCustomerNumberOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The customers' RecordRules (docs/ARCHITECTURE.md §26): a new customer gets
 * the next number of the company's series when it has none (CA000123), is
 * billed in the company's base currency, and a Canadian address has a real
 * province and a well-formed postal code (AddressRules). A tax exemption on
 * file (§19.7) names a type, with its number when the type requires one; a
 * number or an expiry date needs a type. A disabled type may stay on a
 * customer (documents no longer take it). Customers are otherwise plain
 * records, written by the generic routes.
 */
public class CustomerService implements RecordRules {

  private final CompanyApi company;
  private final TakeCustomerNumberOperation takeNumber;
  private final CustomerUsage usage;
  private final TaxApi taxes;

  CustomerService(CompanyApi company, TakeCustomerNumberOperation takeNumber, CustomerUsage usage, TaxApi taxes) {
    this.company = company;
    this.takeNumber = takeNumber;
    this.usage = usage;
    this.taxes = taxes;
  }

  /** Not while a document points at the customer (CustomersApi.addUsageCheck): disable it instead. */
  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !(row.get(Customer.DEF.id().name()) instanceof Number id)
        || !usage.isUsed(uow, rc.companyId(), id.longValue());
  }

  @Override
  public Map<String, Object> assignOnCreate(UnitOfWork uow, RequestContext rc, Map<String, Object> record) {
    if (record.get(Customer.CUSTOMER_NO.name()) != null) {
      return Map.of(); // typed in (an imported customer): kept
    }
    return Map.of(Customer.CUSTOMER_NO.name(), takeNumber.execute(uow, rc.companyId()));
  }

  @Override
  public Map<String, Object> defaults(UnitOfWork uow, RequestContext rc) {
    return company.baseCurrencyId(uow, rc.companyId())
        .<Map<String, Object>>map(id -> Map.of(Customer.CURRENCY_ID.name(), id))
        .orElse(Map.of());
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    AddressRules.check((String) record.get(Customer.COUNTRY_CODE.name()),
        (String) record.get(Customer.PROVINCE_CODE.name()),
        (String) record.get(Customer.POSTAL_CODE.name()), Customer.PROVINCE_CODE.name(),
        Customer.POSTAL_CODE.name(), v);
    checkTaxExemption(uow, rc, record, v);
  }

  private void checkTaxExemption(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    String codeField = Customer.TAX_EXEMPTION_CODE.name();
    String numberField = Customer.TAX_EXEMPTION_NUMBER.name();
    boolean hasNumber = record.get(numberField) instanceof String n && !n.isBlank();
    if (!(record.get(codeField) instanceof String code)) {
      if (hasNumber || record.get(Customer.TAX_EXEMPTION_EXPIRES.name()) != null) {
        v.add(codeField, "REQUIRED", "a tax exemption's number or expiry needs its type");
      }
      return;
    }
    taxes.exemption(uow, rc.companyId(), code).ifPresentOrElse(e -> {
      if (e.enabled() && e.numberRequired() && !hasNumber) {
        v.add(numberField, "REQUIRED", "tax exemption " + code + " needs its certificate number");
      }
    }, () -> v.add(codeField, "UNKNOWN_TAX_EXEMPTION", "no tax exemption type " + code,
        Validation.params("code", code)));
  }
}
