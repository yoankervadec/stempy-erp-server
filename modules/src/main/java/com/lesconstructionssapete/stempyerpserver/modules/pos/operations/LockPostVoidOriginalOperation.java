package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.PostVoidOriginal;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A completed receipt a post-void undoes, locked, with what it checks
 * (docs/ARCHITECTURE.md §33.10, §33.15 step 5b).
 */
public class LockPostVoidOriginalOperation
    implements Operation<LockPostVoidOriginalOperation.Input, Optional<PostVoidOriginal>> {

  public record Input(long companyId, long transactionId) {
  }

  private final PosReturnRepository returns;

  public LockPostVoidOriginalOperation(PosReturnRepository returns) {
    this.returns = returns;
  }

  @Override
  public Optional<PostVoidOriginal> execute(UnitOfWork uow, Input in) {
    return returns.lockForPostVoid(uow, in.companyId(), in.transactionId());
  }
}
