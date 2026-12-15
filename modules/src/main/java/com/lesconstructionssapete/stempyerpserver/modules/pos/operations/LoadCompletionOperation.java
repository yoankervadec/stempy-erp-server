package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.CompletingCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCheckoutRepository.CompletingLine;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A cart as completing it reads it: its header and live lines. The caller holds its lock. */
public class LoadCompletionOperation implements Operation<LoadCompletionOperation.Input,
    Optional<LoadCompletionOperation.Output>> {

  public record Input(long companyId, long transactionId) {
  }

  public record Output(CompletingCart cart, List<CompletingLine> lines) {
  }

  private final PosCheckoutRepository checkout;

  public LoadCompletionOperation(PosCheckoutRepository checkout) {
    this.checkout = checkout;
  }

  @Override
  public Optional<Output> execute(UnitOfWork uow, Input in) {
    return checkout.completingCart(uow, in.companyId(), in.transactionId())
        .map(c -> new Output(c, checkout.completingLines(uow, in.companyId(), in.transactionId())));
  }
}
