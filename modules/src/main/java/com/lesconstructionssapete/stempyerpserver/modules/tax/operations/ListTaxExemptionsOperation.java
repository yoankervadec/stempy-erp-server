package com.lesconstructionssapete.stempyerpserver.modules.tax.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.Exemption;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The enabled tax exemption types, by code. */
public class ListTaxExemptionsOperation implements Operation<ListTaxExemptionsOperation.Input, List<Exemption>> {

  public record Input(long companyId) {
  }

  private final TaxRepository repository;

  public ListTaxExemptionsOperation(TaxRepository repository) {
    this.repository = repository;
  }

  @Override
  public List<Exemption> execute(UnitOfWork uow, Input in) {
    return repository.enabledExemptions(uow, in.companyId());
  }
}
