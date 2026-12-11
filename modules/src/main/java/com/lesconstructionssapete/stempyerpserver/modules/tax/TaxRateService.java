package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.time.LocalDate;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.CheckTaxRowInUseOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The tax rates' RecordRules (docs/ARCHITECTURE.md §19.6): BEFORE_START on
 * validToDate when the validity ends before it starts, and no delete while a
 * group holds the rate (409 RECORD_LOCKED: remove it from its groups, or
 * disable it). Posted documents keep their own snapshot of a rate, so they
 * never depend on its row.
 */
public class TaxRateService implements RecordRules {

  private final CheckTaxRowInUseOperation inUse;

  public TaxRateService(CheckTaxRowInUseOperation inUse) {
    this.inUse = inUse;
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !(row.get(TaxRate.DEF.id().name()) instanceof Number id) || !inUse.execute(uow,
        new CheckTaxRowInUseOperation.Input(CheckTaxRowInUseOperation.Kind.RATE, rc.companyId(), id.longValue()));
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    if (record.get(TaxRate.VALID_FROM_DATE.name()) instanceof LocalDate from
        && record.get(TaxRate.VALID_TO_DATE.name()) instanceof LocalDate to && to.isBefore(from)) {
      v.add(TaxRate.VALID_TO_DATE.name(), "BEFORE_START", "must not be before validFromDate");
    }
  }
}
