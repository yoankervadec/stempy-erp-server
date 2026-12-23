package com.lesconstructionssapete.stempyerpserver.modules.tax.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.Exemption;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The tax exemption type with a code, enabled or not. Input: the code. */
public class FindTaxExemptionOperation implements Operation<FindTaxExemptionOperation.Input, Optional<Exemption>> {

  public record Input(long companyId, String code) {
  }

  private final TaxRepository taxes;

  public FindTaxExemptionOperation(TaxRepository taxes) {
    this.taxes = taxes;
  }

  @Override
  public Optional<Exemption> execute(UnitOfWork uow, Input in) {
    return taxes.exemption(uow, in.companyId(), in.code());
  }
}
