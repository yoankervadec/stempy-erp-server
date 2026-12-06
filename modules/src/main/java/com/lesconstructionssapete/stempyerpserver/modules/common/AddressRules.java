package com.lesconstructionssapete.stempyerpserver.modules.common;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.shared.CanadianAddress;

/**
 * What a Canadian address must look like (CanadianAddress), as field errors
 * of the record that holds it (a customer, a site). Addresses in other
 * countries are taken as typed.
 */
public final class AddressRules {

  /** Every ISO 3166-1 alpha-2 country code the JDK knows, as one alternation: a countryCode field's pattern. */
  public static final String COUNTRY_PATTERN = Arrays.stream(Locale.getISOCountries()).sorted()
      .collect(Collectors.joining("|"));

  private AddressRules() {
  }

  /**
   * Adds UNKNOWN_PROVINCE (param country) on {@code provinceField} and
   * INVALID_FORMAT on {@code postalField} for a Canadian address that breaks
   * the rules. Nothing for another country, or a missing value.
   */
  public static void check(String country, String province, String postalCode, String provinceField, String postalField,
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
