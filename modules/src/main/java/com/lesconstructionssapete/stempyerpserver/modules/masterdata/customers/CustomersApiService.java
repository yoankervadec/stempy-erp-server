package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations.FindCustomerOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations.FindCustomersOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations.LockCustomerOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations.SearchCustomersOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Implements CustomersApi (orchestrator): runs in the caller's transaction. */
public class CustomersApiService implements CustomersApi {

  private final FindCustomerOperation findCustomer;
  private final CustomerUsage usage;

  private final LockCustomerOperation lockCustomer;
  private final FindCustomersOperation findCustomers;
  private final SearchCustomersOperation searchCustomers;

  CustomersApiService(FindCustomerOperation findCustomer, CustomerUsage usage,
      LockCustomerOperation lockCustomer, FindCustomersOperation findCustomers,
      SearchCustomersOperation searchCustomers) {
    this.findCustomer = findCustomer;
    this.usage = usage;
    this.lockCustomer = lockCustomer;
    this.findCustomers = findCustomers;
    this.searchCustomers = searchCustomers;
  }

  @Override
  public Map<Long, CustomerInfo> customers(UnitOfWork uow, long companyId, Collection<Long> customerIds) {
    return findCustomers.execute(uow, new FindCustomersOperation.Input(companyId, customerIds));
  }

  @Override
  public List<CustomerMatch> search(UnitOfWork uow, long companyId, String text, int limit) {
    return searchCustomers.execute(uow, new SearchCustomersOperation.Input(companyId, text, limit));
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
