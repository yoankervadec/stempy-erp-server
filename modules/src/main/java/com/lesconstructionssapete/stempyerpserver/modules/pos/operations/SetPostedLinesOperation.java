package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Each line of a cart being completed: the invoice or credit note line it
 * was posted as (docs/ARCHITECTURE.md §33.10), so a return finds what it
 * credits.
 */
public class SetPostedLinesOperation implements Operation<SetPostedLinesOperation.Input, Void> {

  /** @param postedByLine cart line id -> posted line id */
  public record Input(long companyId, Map<Long, Long> postedByLine) {
  }

  private final PosReturnRepository returns;

  public SetPostedLinesOperation(PosReturnRepository returns) {
    this.returns = returns;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    returns.setPostedLines(uow, in.companyId(), in.postedByLine());
    return null;
  }
}
