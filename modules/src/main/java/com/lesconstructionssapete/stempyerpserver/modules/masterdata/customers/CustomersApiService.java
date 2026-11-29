package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations.FindCustomerOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Implements CustomersApi (orchestrator): runs in the caller's transaction. */
public class CustomersApiService implements CustomersApi {

  private final FindCustomerOperation findCustomer;

  public CustomersApiService(FindCustomerOperation findCustomer) {
    this.findCustomer = findCustomer;
  }

  @Override
  public Optional<CustomerInfo> customer(UnitOfWork uow, long companyId, long customerId) {
    return findCustomer.execute(uow, new FindCustomerOperation.Input(companyId, customerId));
  }
}
