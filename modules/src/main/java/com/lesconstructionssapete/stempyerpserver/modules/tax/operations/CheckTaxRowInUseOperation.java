package com.lesconstructionssapete.stempyerpserver.modules.tax.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxAdminRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Whether a live row still uses a rate (a group line) or a group (a rule):
 * such a rate or group can't be deleted.
 */
public class CheckTaxRowInUseOperation implements Operation<CheckTaxRowInUseOperation.Input, Boolean> {

  public enum Kind {
    RATE, GROUP
  }

  public record Input(Kind kind, long companyId, long id) {
  }

  private final TaxAdminRepository taxes;

  public CheckTaxRowInUseOperation(TaxAdminRepository taxes) {
    this.taxes = taxes;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    return switch (in.kind()) {
      case RATE -> taxes.rateInUse(uow, in.companyId(), in.id());
      case GROUP -> taxes.groupInUse(uow, in.companyId(), in.id());
    };
  }
}
