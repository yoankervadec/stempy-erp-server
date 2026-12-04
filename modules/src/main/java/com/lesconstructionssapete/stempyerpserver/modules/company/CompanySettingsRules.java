package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.shared.CanadianAddress;

/**
 * The company's settings beyond their fields' own checks: a Canadian address
 * has a province or territory and a postal code written A1A 1A1, as a
 * customer's (CanadianAddress). Another country's address is taken as typed.
 */
public class CompanySettingsRules implements RecordRules {

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    String country = (String) record.get(Company.COUNTRY_CODE.name());
    if (!CanadianAddress.COUNTRY.equals(country)) {
      return;
    }
    String province = (String) record.get(Company.PROVINCE_CODE.name());
    if (province != null && !CanadianAddress.isProvince(province)) {
      v.add(Company.PROVINCE_CODE.name(), "UNKNOWN_PROVINCE", "isn't a province or territory of " + country,
          Validation.params("country", country));
    }
    String postal = (String) record.get(Company.POSTAL_CODE.name());
    if (postal != null && !CanadianAddress.isPostalCode(postal)) {
      v.add(Company.POSTAL_CODE.name(), "INVALID_FORMAT", "must be written A1A 1A1");
    }
  }
}
