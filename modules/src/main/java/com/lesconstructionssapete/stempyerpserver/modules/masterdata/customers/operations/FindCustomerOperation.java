package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live customer of the company, as CustomersApi describes it. */
public class FindCustomerOperation implements Operation<FindCustomerOperation.Input, Optional<CustomerInfo>> {

  public record Input(long companyId, long customerId) {
  }

  private final CustomerRepository customers;

  public FindCustomerOperation(CustomerRepository customers) {
    this.customers = customers;
  }

  @Override
  public Optional<CustomerInfo> execute(UnitOfWork uow, Input in) {
    return customers.find(uow, in.companyId(), in.customerId());
  }
}
