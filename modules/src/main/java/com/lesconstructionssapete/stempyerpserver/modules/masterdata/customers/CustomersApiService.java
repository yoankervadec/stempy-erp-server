package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import java.util.Objects;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations.FindCustomerOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations.LockCustomerOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Implements CustomersApi (orchestrator): runs in the caller's transaction. */
public class CustomersApiService implements CustomersApi {

  private final FindCustomerOperation findCustomer;
  private final CustomerUsage usage;

  private final LockCustomerOperation lockCustomer;

  CustomersApiService(FindCustomerOperation findCustomer, CustomerUsage usage,
      LockCustomerOperation lockCustomer) {
    this.findCustomer = findCustomer;
    this.usage = usage;
    this.lockCustomer = lockCustomer;
  }

  @Override
  public void addUsageCheck(UsageCheck check) {
    usage.add(Objects.requireNonNull(check, "check"));
  }

  @Override
  public Optional<CustomerInfo> customer(UnitOfWork uow, long companyId, long customerId) {
    return findCustomer.execute(uow, new FindCustomerOperation.Input(companyId, customerId));
  }

  @Override
  public Optional<CustomerInfo> lock(UnitOfWork uow, long companyId, long customerId) {
    return lockCustomer.execute(uow, new LockCustomerOperation.Input(companyId, customerId));
  }
}
