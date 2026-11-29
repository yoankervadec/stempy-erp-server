package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.UsageCheck;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The checks later modules registered (CustomersApi.addUsageCheck): whether
 * something of theirs points at a customer, so it can't be deleted. Filled
 * at startup, read on every delete and every customer's _meta.
 */
final class CustomerUsage {

  private final List<UsageCheck> checks = new CopyOnWriteArrayList<>();

  void add(UsageCheck check) {
    checks.add(check);
  }

  boolean isUsed(UnitOfWork uow, long companyId, long customerId) {
    for (UsageCheck c : checks) {
      if (c.isUsed(uow, companyId, customerId)) {
        return true;
      }
    }
    return false;
  }
}
