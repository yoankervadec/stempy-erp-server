package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.CheckTaxRowInUseOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A tax group's rules (docs/ARCHITECTURE.md §19.6): each rate once per group
 * (DUPLICATE_RATE, as setup says it), and no delete while a rule names the
 * group (409 RECORD_LOCKED: change or delete its rules first, or disable it).
 */
public class TaxGroupService implements DocumentRules {

  static final String LINES = TaxGroup.LINES_REL.name();

  private final CheckTaxRowInUseOperation inUse;

  public TaxGroupService(CheckTaxRowInUseOperation inUse) {
    this.inUse = inUse;
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !(row.get(TaxGroup.DEF.id().name()) instanceof Number id) || !inUse.execute(uow,
        new CheckTaxRowInUseOperation.Input(CheckTaxRowInUseOperation.Kind.GROUP, rc.companyId(), id.longValue()));
  }

  @Override
  public void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    String rate = TaxGroupLine.TAX_RATE_ID.name();
    Set<Object> rates = new HashSet<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      Object rateId = draft.get(LINES, i, rate);
      if (rateId != null && !rates.add(rateId)) {
        v.add(LINES + "[" + i + "]." + rate, "DUPLICATE_RATE", "the group already holds this rate");
      }
    }
  }
}
