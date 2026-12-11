package com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.NumberSeriesAdminRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Whether the company has, or had, a series of the document type with the code (codes are never reused). */
public class CheckSeriesCodeTakenOperation implements Operation<CheckSeriesCodeTakenOperation.Input, Boolean> {

  public record Input(long companyId, String documentType, String code) {
  }

  private final NumberSeriesAdminRepository repository;

  public CheckSeriesCodeTakenOperation(NumberSeriesAdminRepository repository) {
    this.repository = repository;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return repository.codeTaken(uow, in.companyId(), in.documentType(), in.code());
  }
}
