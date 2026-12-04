package com.lesconstructionssapete.stempyerpserver.shared;

import java.util.Set;
import java.util.regex.Pattern;

/**
 * What a Canadian address must look like: a province or territory code, and a
 * postal code written A1A 1A1. Pure rules, shared by every address the server
 * keeps (customers, the company's own); each caller reports a problem its own
 * way.
 */
public final class CanadianAddress {

  /** ISO 3166-1 alpha-2 for Canada. */
  public static final String COUNTRY = "CA";

  /** The 13 provinces and territories, as in tax_jurisdictions (CA-QC...). */
  public static final Set<String> PROVINCES = Set.of(
      "AB", "BC", "MB", "NB", "NL", "NS", "NT", "NU", "ON", "PE", "QC", "SK", "YT");

  /** Canada Post's format; the letters D, F, I, O, Q, U never appear, W and Z never first. */
  private static final Pattern POSTAL_CODE = Pattern.compile(
      "[ABCEGHJ-NPRSTVXY][0-9][ABCEGHJ-NPRSTV-Z] [0-9][ABCEGHJ-NPRSTV-Z][0-9]");

  private CanadianAddress() {
  }

  public static boolean isProvince(String code) {
    return code != null && PROVINCES.contains(code);
  }

  public static boolean isPostalCode(String code) {
    return code != null && POSTAL_CODE.matcher(code).matches();
  }
}
