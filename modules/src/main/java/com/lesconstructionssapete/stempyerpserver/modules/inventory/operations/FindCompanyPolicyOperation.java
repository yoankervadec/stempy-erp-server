package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.NegativeStockPolicy;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * The negative stock policy of the company's inventory setup (ALLOW, WARN,
 * BLOCK); empty when it has no setup. Input: the company id.
 */
public class FindCompanyPolicyOperation implements Operation<Long, Optional<NegativeStockPolicy>> {

  private final LedgerRepository ledger;

  public FindCompanyPolicyOperation(LedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Optional<NegativeStockPolicy> execute(UnitOfWork uow, Long companyId) {
    return ledger.companyPolicy(uow, companyId);
  }
}
