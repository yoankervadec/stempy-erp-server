package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.shared.CanadianAddress;

/**
 * What a Canadian address must look like (CanadianAddress), as a customer's
 * field errors. Addresses in other countries are taken as typed.
 */
final class AddressRules {

  private AddressRules() {
  }

  /**
   * Adds UNKNOWN_PROVINCE (param country) on {@code provinceField} and
   * INVALID_FORMAT on {@code postalField} for a Canadian address that breaks
   * the rules. Nothing for another country, or a missing value.
   */
  static void check(String country, String province, String postalCode, String provinceField, String postalField,
      Validation v) {
    if (!CanadianAddress.COUNTRY.equals(country)) {
      return;
    }
    if (province != null && !CanadianAddress.isProvince(province)) {
      v.add(provinceField, "UNKNOWN_PROVINCE", "isn't a province or territory of " + country,
          Validation.params("country", country));
    }
    if (postalCode != null && !CanadianAddress.isPostalCode(postalCode)) {
      v.add(postalField, "INVALID_FORMAT", "must be written A1A 1A1");
    }
  }
}
