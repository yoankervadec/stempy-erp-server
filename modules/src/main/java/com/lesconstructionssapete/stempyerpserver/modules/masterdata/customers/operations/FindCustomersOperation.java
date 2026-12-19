package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations;

import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Live customers of the company, by id, as CustomersApi describes them. */
public class FindCustomersOperation implements Operation<FindCustomersOperation.Input, Map<Long, CustomerInfo>> {

  public record Input(long companyId, Collection<Long> customerIds) {
  }

  private final CustomerRepository customers;

  public FindCustomersOperation(CustomerRepository customers) {
    this.customers = customers;
  }

  @Override
  public Map<Long, CustomerInfo> execute(UnitOfWork uow, Input in) {
    return customers.findAll(uow, in.companyId(), in.customerIds());
  }
}
