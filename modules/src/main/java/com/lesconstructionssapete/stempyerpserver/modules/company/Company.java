package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.time.Instant;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;

/**
 * The company itself (companies, docs/ARCHITECTURE.md §25.2): its settings
 * as the people working in it see them. The company column is the id, so
 * every read and write is scoped to the request's company: a caller sees
 * exactly one row, their own.
 *
 * The description, the default language and the print settings (legal name,
 * address, phone, email, GST/QST numbers: what PDFs print, §29) change
 * through the API; the logo has routes of its own (CompanyLogoController). The
 * code, the base currency and the enabled flag are set when the company is
 * made (SQL today): amounts already posted are in the base currency, and
 * disabling the company would lock out everyone in it.
 */
public class Company {

  /** ISO 3166-1 alpha-2 country codes, as customers take them. */
  static final String COUNTRY_PATTERN = Arrays.stream(Locale.getISOCountries()).sorted()
      .collect(Collectors.joining("|"));

  /** A business number with its GST/HST program account, the space optional: 123456789 RT0001. */
  static final String GST_PATTERN = "[0-9]{9} ?RT ?[0-9]{4}";

  /** A Revenu Québec identification number with its QST file: 1234567890 TQ0001. */
  static final String QST_PATTERN = "[0-9]{10} ?TQ ?[0-9]{4}";

  /** "fr|en": the languages the server writes in, as stored. */
  static final String LANGUAGE_PATTERN = Arrays.stream(Language.values()).map(Language::code)
      .collect(Collectors.joining("|"));

  public static final EntityDefinition<Company> DEF = EntityDefinition.of("company", "companies", Company::new)
      .companyColumn("id")
      .audit("created_at", "created_by", "updated_at", "updated_by");

  public static final Field<Company, Long> ID = DEF.id("id", Company::id, Company::setId);

  public static final Field<Company, Long> VERSION = DEF.version("version", Company::version, Company::setVersion);

  public static final Field<Company, String> CODE = DEF.string(
      "code", "code", Company::code, Company::setCode)
      .readOnly().filterable().sortable();

  public static final Field<Company, String> DESCRIPTION = DEF.string(
      "description", "description", Company::description, Company::setDescription)
      .maxLength(255).filterable().sortable();

  /** ISO 4217, e.g. CAD: what every amount of the company is in, unless it says otherwise. */
  public static final Field<Company, String> BASE_CURRENCY_CODE = DEF.string(
      "baseCurrencyCode", "base_currency_code", Company::baseCurrencyCode, Company::setBaseCurrencyCode)
      .readOnly().filterable();

  /** What the server writes in for users who chose no language of their own. */
  public static final Field<Company, String> DEFAULT_LANGUAGE = DEF.string(
      "defaultLanguage", "default_language", Company::defaultLanguage, Company::setDefaultLanguage)
      .required().pattern(LANGUAGE_PATTERN).filterable();

  /**
   * What day it is for the company's documents and postings, and how moments
   * are shown to users who chose no zone of their own (§23.15 C13): an IANA
   * region id, checked by CompanySettingsRules.
   */
  public static final Field<Company, String> TIME_ZONE = DEF.string(
      "timeZone", "time_zone", Company::timeZone, Company::setTimeZone)
      .required().maxLength(50).filterable();

  /** The name printed on documents ("Les Constructions Sapete inc."); null: the description. */
  public static final Field<Company, String> LEGAL_NAME = DEF.string(
      "legalName", "legal_name", Company::legalName, Company::setLegalName)
      .maxLength(255);

  public static final Field<Company, String> EMAIL = DEF.string(
      "email", "email", Company::email, Company::setEmail)
      .maxLength(254).pattern("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

  public static final Field<Company, String> PHONE = DEF.string(
      "phone", "phone", Company::phone, Company::setPhone)
      .maxLength(30).pattern("[0-9+()\\-. ]*(x|ext\\.? ?)?[0-9]*");

  public static final Field<Company, String> ADDRESS_LINE1 = DEF.string(
      "addressLine1", "address_line1", Company::addressLine1, Company::setAddressLine1)
      .maxLength(100);

  public static final Field<Company, String> ADDRESS_LINE2 = DEF.string(
      "addressLine2", "address_line2", Company::addressLine2, Company::setAddressLine2)
      .maxLength(100);

  public static final Field<Company, String> CITY = DEF.string(
      "city", "city", Company::city, Company::setCity)
      .maxLength(50);

  public static final Field<Company, String> PROVINCE_CODE = DEF.string(
      "provinceCode", "province_code", Company::provinceCode, Company::setProvinceCode)
      .maxLength(3).pattern("[A-Z0-9]{1,3}");

  public static final Field<Company, String> POSTAL_CODE = DEF.string(
      "postalCode", "postal_code", Company::postalCode, Company::setPostalCode)
      .maxLength(20);

  public static final Field<Company, String> COUNTRY_CODE = DEF.string(
      "countryCode", "country_code", Company::countryCode, Company::setCountryCode)
      .required().maxLength(2).pattern(COUNTRY_PATTERN);

  /** GST/HST registration number, printed on invoices: 123456789 RT0001. */
  public static final Field<Company, String> GST_NUMBER = DEF.string(
      "gstNumber", "gst_number", Company::gstNumber, Company::setGstNumber)
      .maxLength(20).pattern(GST_PATTERN);

  /** QST registration number, printed on invoices: 1234567890 TQ0001. */
  public static final Field<Company, String> QST_NUMBER = DEF.string(
      "qstNumber", "qst_number", Company::qstNumber, Company::setQstNumber)
      .maxLength(20).pattern(QST_PATTERN);

  public static final Field<Company, Boolean> IS_ENABLED = DEF.bool(
      "isEnabled", "is_enabled", Company::isEnabled, Company::setEnabled)
      .readOnly();

  public static final Field<Company, Instant> CREATED_AT = DEF.instant(
      "createdAt", "created_at", Company::createdAt, Company::setCreatedAt).readOnly();

  public static final Field<Company, Long> CREATED_BY = DEF.integer(
      "createdBy", "created_by", Company::createdBy, Company::setCreatedBy).readOnly();

  public static final Field<Company, Instant> UPDATED_AT = DEF.instant(
      "updatedAt", "updated_at", Company::updatedAt, Company::setUpdatedAt).readOnly();

  public static final Field<Company, Long> UPDATED_BY = DEF.integer(
      "updatedBy", "updated_by", Company::updatedBy, Company::setUpdatedBy).readOnly();

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    DEF.titleField(CODE).subtitleField(DESCRIPTION)
        .listColumns(CODE, DESCRIPTION, BASE_CURRENCY_CODE, DEFAULT_LANGUAGE);
    COUNTRY_CODE.defaultValue("CA");
    ADDRESS_LINE2.quickEntry(false);
  }

  private Long id;
  private Long version;
  private String code;
  private String description;
  private String baseCurrencyCode;
  private String defaultLanguage;
  private String timeZone;
  private boolean enabled;
  private String legalName;
  private String email;
  private String phone;
  private String addressLine1;
  private String addressLine2;
  private String city;
  private String provinceCode;
  private String postalCode;
  private String countryCode;
  private String gstNumber;
  private String qstNumber;
  private Instant createdAt;
  private Long createdBy;
  private Instant updatedAt;
  private Long updatedBy;

  public Long id() {
    return id;
  }

  public void setId(Long id) {
    this.id = id;
  }

  public Long version() {
    return version;
  }

  public void setVersion(Long version) {
    this.version = version;
  }

  public String code() {
    return code;
  }

  public void setCode(String code) {
    this.code = code;
  }

  public String description() {
    return description;
  }

  public void setDescription(String description) {
    this.description = description;
  }

  public String baseCurrencyCode() {
    return baseCurrencyCode;
  }

  public void setBaseCurrencyCode(String baseCurrencyCode) {
    this.baseCurrencyCode = baseCurrencyCode;
  }

  public String defaultLanguage() {
    return defaultLanguage;
  }

  public void setDefaultLanguage(String defaultLanguage) {
    this.defaultLanguage = defaultLanguage;
  }

  public String timeZone() {
    return timeZone;
  }

  public void setTimeZone(String timeZone) {
    this.timeZone = timeZone;
  }

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  public Instant createdAt() {
    return createdAt;
  }

  public void setCreatedAt(Instant createdAt) {
    this.createdAt = createdAt;
  }

  public Long createdBy() {
    return createdBy;
  }

  public void setCreatedBy(Long createdBy) {
    this.createdBy = createdBy;
  }

  public Instant updatedAt() {
    return updatedAt;
  }

  public void setUpdatedAt(Instant updatedAt) {
    this.updatedAt = updatedAt;
  }

  public Long updatedBy() {
    return updatedBy;
  }

  public void setUpdatedBy(Long updatedBy) {
    this.updatedBy = updatedBy;
  }

  public String legalName() {
    return legalName;
  }

  public void setLegalName(String legalName) {
    this.legalName = legalName;
  }

  public String email() {
    return email;
  }

  public void setEmail(String email) {
    this.email = email;
  }

  public String phone() {
    return phone;
  }

  public void setPhone(String phone) {
    this.phone = phone;
  }

  public String addressLine1() {
    return addressLine1;
  }

  public void setAddressLine1(String addressLine1) {
    this.addressLine1 = addressLine1;
  }

  public String addressLine2() {
    return addressLine2;
  }

  public void setAddressLine2(String addressLine2) {
    this.addressLine2 = addressLine2;
  }

  public String city() {
    return city;
  }

  public void setCity(String city) {
    this.city = city;
  }

  public String provinceCode() {
    return provinceCode;
  }

  public void setProvinceCode(String provinceCode) {
    this.provinceCode = provinceCode;
  }

  public String postalCode() {
    return postalCode;
  }

  public void setPostalCode(String postalCode) {
    this.postalCode = postalCode;
  }

  public String countryCode() {
    return countryCode;
  }

  public void setCountryCode(String countryCode) {
    this.countryCode = countryCode;
  }

  public String gstNumber() {
    return gstNumber;
  }

  public void setGstNumber(String gstNumber) {
    this.gstNumber = gstNumber;
  }

  public String qstNumber() {
    return qstNumber;
  }

  public void setQstNumber(String qstNumber) {
    this.qstNumber = qstNumber;
  }
}
