package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.OriginalLine;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The lines of the company's transactions a return names, by id (docs/ARCHITECTURE.md §33.10). */
public class LoadReturnOriginalsOperation implements Operation<LoadReturnOriginalsOperation.Input, Map<Long, OriginalLine>> {

  public record Input(long companyId, Collection<Long> lineIds) {
  }

  private final PosReturnRepository returns;

  public LoadReturnOriginalsOperation(PosReturnRepository returns) {
    this.returns = returns;
  }

  @Override
  public Map<Long, OriginalLine> execute(UnitOfWork uow, Input in) {
    return returns.originals(uow, in.companyId(), in.lineIds());
  }
}
