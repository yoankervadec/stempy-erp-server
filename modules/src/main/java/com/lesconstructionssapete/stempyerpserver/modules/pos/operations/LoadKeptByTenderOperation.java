package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What completed transactions still hold per tender type (docs/ARCHITECTURE.md
 * §33.10): what they kept (cash less the change) less what returns of their
 * lines already refunded on it. What a refund of them may go back to.
 */
public class LoadKeptByTenderOperation implements Operation<LoadKeptByTenderOperation.Input, Map<Long, BigDecimal>> {

  public record Input(long companyId, Collection<Long> transactionIds) {
  }

  private final PosReturnRepository returns;

  public LoadKeptByTenderOperation(PosReturnRepository returns) {
    this.returns = returns;
  }

  @Override
  public Map<Long, BigDecimal> execute(UnitOfWork uow, Input in) {
    Map<Long, BigDecimal> kept = new LinkedHashMap<>(returns.keptByTender(uow, in.companyId(),
        in.transactionIds()));
    returns.refundedByTender(uow, in.companyId(), in.transactionIds()).forEach((tender, refunded) ->
        kept.merge(tender, refunded, BigDecimal::add));
    return kept;
  }
}
