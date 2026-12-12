package com.lesconstructionssapete.stempyerpserver.modules.devices.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository.KeyMatch;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The company's live workstation with this id (DevicesApi.workstationById); reads only. */
public class FindWorkstationOperation implements Operation<FindWorkstationOperation.Input, Optional<KeyMatch>> {

  public record Input(long companyId, long id) {
  }

  private final WorkstationRepository repository;

  public FindWorkstationOperation(WorkstationRepository repository) {
    this.repository = repository;
  }

  @Override
  public Optional<KeyMatch> execute(UnitOfWork uow, Input in) {
    return repository.findLive(uow, in.companyId(), in.id());
  }
}
