package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerMatch;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Enabled customers found by number, name or phone, at most a limit. */
public class SearchCustomersOperation implements Operation<SearchCustomersOperation.Input, List<CustomerMatch>> {

  public record Input(long companyId, String text, int limit) {
  }

  private final CustomerRepository repository;

  public SearchCustomersOperation(CustomerRepository repository) {
    this.repository = repository;
  }

  @Override
  public List<CustomerMatch> execute(UnitOfWork uow, Input in) {
    return repository.search(uow, in.companyId(), in.text(), in.limit());
  }
}
