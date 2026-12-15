package com.lesconstructionssapete.stempyerpserver.modules.gl.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.gl.DimensionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.gl.DimensionRepository.ValueRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A dimension value of a company by id, with its dimension's code; empty when it is another company's. */
public class FindDimensionValueOperation implements Operation<FindDimensionValueOperation.Input, Optional<ValueRow>> {

  public record Input(long companyId, long valueId) {
  }

  private final DimensionRepository repository;

  public FindDimensionValueOperation(DimensionRepository repository) {
    this.repository = repository;
  }

  @Override
  public Optional<ValueRow> execute(UnitOfWork uow, Input in) {
    return repository.findValue(uow, in.companyId(), in.valueId());
  }
}
