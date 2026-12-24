package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.TillTender;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's enabled tender types, in their buttons' order. */
public class ListTillTendersOperation implements Operation<ListTillTendersOperation.Input, List<TillTender>> {

  public record Input(long companyId) {
  }

  private final PosSessionRepository repository;

  public ListTillTendersOperation(PosSessionRepository repository) {
    this.repository = repository;
  }

  @Override
  public List<TillTender> execute(UnitOfWork uow, Input in) {
    return repository.tillTenders(uow, in.companyId());
  }
}
