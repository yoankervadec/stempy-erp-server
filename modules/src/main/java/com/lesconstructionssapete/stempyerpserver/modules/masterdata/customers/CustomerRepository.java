package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;

/** What the customers module reads beyond the generic routes. Raw JDBC, no rules. */
public class CustomerRepository {

  /** A live customer of the company. */
  public Optional<CustomerInfo> find(UnitOfWork uow, long companyId, long id) {
    return Select.from(Customer.DEF).where(Customer.DEF.id().eq(id)).first(uow, companyId)
        .map(c -> new CustomerInfo(c.id(), c.customerNo(), c.name(), c.addressLine1(), c.addressLine2(), c.city(),
            c.provinceCode(), c.postalCode(), c.countryCode(), c.currencyId(), c.language(), c.isEnabled()));
  }

  /** Whether a customer of the company has this number, deleted ones included (their numbers stay taken). */
  public boolean numberTaken(UnitOfWork uow, long companyId, String customerNo) {
    return Select.from(Customer.DEF).includeDeleted().where(Customer.CUSTOMER_NO.eq(customerNo))
        .exists(uow, companyId);
  }
}
