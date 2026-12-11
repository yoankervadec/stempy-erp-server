package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.shared.TimeZones;

/**
 * Reads a new company from a body in the API's field names, reporting every
 * problem at once (docs/ARCHITECTURE.md §34): code (upper-case letters, digits,
 * '_' and '-'), description, baseCurrencyCode (ISO 4217), defaultLanguage
 * (fr, en), timeZone (a region, America/Toronto), countryCode (ISO 3166-1).
 * The code's uniqueness is the service's. The other settings (legal name,
 * address, tax numbers, logo) are changed afterwards, as always.
 */
public final class CompanyForm {

  static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Z0-9_-]{0,49}");

  private static final Set<String> FIELDS = Set.of("code", "description", "baseCurrencyCode", "defaultLanguage",
      "timeZone", "countryCode");

  /** A company as it is created. */
  public record NewCompany(String code, String description, String baseCurrencyCode, String defaultLanguage,
      String timeZone, String countryCode) {
  }

  private CompanyForm() {
  }

  public static NewCompany parse(JsonNode body) {
    if (body == null || !body.isObject()) {
      throw new ValidationFailedException("The company must be a JSON object");
    }
    Validation v = Validation.check();
    for (Iterator<String> it = body.fieldNames(); it.hasNext();) {
      String f = it.next();
      if (!FIELDS.contains(f)) {
        v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
    String code = text(v, body, "code", true, 50);
    String description = text(v, body, "description", false, 255);
    String currency = text(v, body, "baseCurrencyCode", true, 3);
    String language = text(v, body, "defaultLanguage", true, 2);
    String zone = text(v, body, "timeZone", true, 50);
    String country = text(v, body, "countryCode", true, 2);
    if (code != null && !CODE.matcher(code).matches()) {
      v.add("code", "INVALID_FORMAT", "upper-case letters, digits, '_' and '-', starting with a letter or digit");
    }
    if (currency != null && java.util.Currency.getAvailableCurrencies().stream()
        .noneMatch(c -> c.getCurrencyCode().equals(currency))) {
      v.add("baseCurrencyCode", "UNKNOWN_CURRENCY", "isn't an ISO 4217 currency code such as CAD");
    }
    if (language != null && Language.fromCode(language).map(l -> !l.code().equals(language)).orElse(true)) {
      v.add("defaultLanguage", "INVALID_VALUE", "must be one of " + Company.LANGUAGE_PATTERN.replace('|', ','),
          Validation.params("value", language));
    }
    if (zone != null && !TimeZones.isRegion(zone)) {
      v.add("timeZone", "UNKNOWN_TIME_ZONE", "isn't a time zone region such as America/Toronto");
    }
    if (country != null && !Set.of(Locale.getISOCountries()).contains(country)) {
      v.add("countryCode", "INVALID_VALUE", "isn't an ISO 3166-1 country code such as CA",
          Validation.params("value", country));
    }
    v.throwIfInvalid();
    return new NewCompany(code, description, currency, language, zone, country);
  }

  private static String text(Validation v, JsonNode body, String field, boolean required, int max) {
    JsonNode n = body.get(field);
    if (n == null || n.isNull()) {
      if (required) {
        v.add(field, "REQUIRED", "is required");
      }
      return null;
    }
    if (!n.isTextual() || n.textValue().isBlank()) {
      v.add(field, "INVALID_TYPE", "must be a text");
      return null;
    }
    v.maxLength(field, n.textValue(), max);
    return n.textValue().strip();
  }
}
