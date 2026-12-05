package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.CustomerActivity;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A customer's posted invoices, open drafts and last invoice date (§23.15 D16). */
public class LoadCustomerActivityOperation implements Operation<LoadCustomerActivityOperation.Input, CustomerActivity> {

  public record Input(long companyId, long customerId) {
  }

  private final SalesRepository sales;

  public LoadCustomerActivityOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public CustomerActivity execute(UnitOfWork uow, Input in) {
    return sales.customerActivity(uow, in.companyId(), in.customerId());
  }
}
