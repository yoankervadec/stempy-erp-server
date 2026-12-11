package com.lesconstructionssapete.stempyerpserver.modules.tax.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxSetupRepository;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxSetupRepository.Table;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The id of the company's tax row with this code, enabled or not. */
public class FindTaxIdOperation implements Operation<FindTaxIdOperation.Input, Optional<Long>> {

  public record Input(Table table, long companyId, String code) {
  }

  private final TaxSetupRepository taxes;

  public FindTaxIdOperation(TaxSetupRepository taxes) {
    this.taxes = taxes;
  }

  @Override
  public Optional<Long> execute(UnitOfWork uow, Input in) {
    return taxes.idOf(uow, in.table(), in.companyId(), in.code());
  }
}
