package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether the customer has a live invoice, draft or posted, or a payment: then it can't be deleted (§28.9). */
public class CheckCustomerInvoicesOperation implements Operation<CheckCustomerInvoicesOperation.Input, Boolean> {

  public record Input(long companyId, long customerId) {
  }

  private final SalesRepository sales;

  public CheckCustomerInvoicesOperation(SalesRepository sales) {
    this.sales = sales;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return sales.customerHasInvoices(uow, in.companyId(), in.customerId());
  }
}
