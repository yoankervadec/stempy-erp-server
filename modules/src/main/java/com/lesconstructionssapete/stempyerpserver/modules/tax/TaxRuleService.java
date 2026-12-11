package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.time.LocalDate;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.CheckTaxRuleOverlapOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The tax rules' RecordRules (docs/ARCHITECTURE.md §19.6), enforced by the
 * generic create and update, as setup checks a profile's rules
 * (TaxSetupService):
 * <ul>
 * <li>BEFORE_START on validToDate: the validity ends before it starts.</li>
 * <li>OVERLAPPING_RULE on validFromDate: another live rule of the
 * jurisdiction and category, enabled or not, applies on some of these days.
 * The engine refuses to choose between two rules; a disabled one counts, so
 * enabling it again can't create an overlap. (The unique key catches a
 * concurrent rule starting the same day: 409 DUPLICATE_VALUE.)</li>
 * </ul>
 * Unknown or disabled references are left to the generic checks.
 */
public class TaxRuleService implements RecordRules {

  private final CheckTaxRuleOverlapOperation checkOverlap;

  public TaxRuleService(CheckTaxRuleOverlapOperation checkOverlap) {
    this.checkOverlap = checkOverlap;
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    LocalDate from = record.get(TaxRule.VALID_FROM_DATE.name()) instanceof LocalDate d ? d : null;
    LocalDate to = record.get(TaxRule.VALID_TO_DATE.name()) instanceof LocalDate d ? d : null;
    if (from == null) {
      return;
    }
    if (to != null && to.isBefore(from)) {
      v.add(TaxRule.VALID_TO_DATE.name(), "BEFORE_START", "must not be before validFromDate");
      return;
    }
    if (record.get(TaxRule.JURISDICTION_ID.name()) instanceof Long jurisdiction
        && record.get(TaxRule.TAX_CATEGORY_ID.name()) instanceof Long category) {
      Long id = record.get(TaxRule.DEF.id().name()) instanceof Long l ? l : null;
      if (checkOverlap.execute(uow, new CheckTaxRuleOverlapOperation.Input(rc.companyId(), jurisdiction, category,
          from, to, id))) {
        v.add(TaxRule.VALID_FROM_DATE.name(), "OVERLAPPING_RULE",
            "another rule of this jurisdiction and category applies on some of these days");
      }
    }
  }
}
