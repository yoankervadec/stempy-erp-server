package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A live customer of the company, its row locked until the caller ends (CustomersApi.lock). */
public class LockCustomerOperation implements Operation<LockCustomerOperation.Input, Optional<CustomerInfo>> {

  public record Input(long companyId, long customerId) {
  }

  private final CustomerRepository customers;

  public LockCustomerOperation(CustomerRepository customers) {
    this.customers = customers;
  }

  @Override
  public Optional<CustomerInfo> execute(UnitOfWork uow, Input in) {
    return customers.lock(uow, in.companyId(), in.customerId());
  }
}
