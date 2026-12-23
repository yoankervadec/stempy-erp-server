package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import com.lesconstructionssapete.stempyerpserver.modules.common.AddressRules;
import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.Currency;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;

/**
 * A customer of the company (customers, docs/ARCHITECTURE.md §26): who it
 * sells to, where it bills them, in which currency and language. Plain master
 * data on the generic entity routes; CustomerService adds the defaults and
 * the address rules the fields can't say.
 *
 * The address is the billing address. countryCode is ISO 3166-1 alpha-2 (CA),
 * provinceCode the subdivision without its country (QC): together, a tax place
 * of supply (CA-QC).
 */
public class Customer extends StandardEntity {

  /** "fr|en": the languages the server writes in. */
  static final String LANGUAGE_PATTERN = Arrays.stream(Language.values()).map(Language::code)
      .collect(Collectors.joining("|"));

  public static final EntityDefinition<Customer> DEF = Entities.define("customer", "customers", Customer::new);

  /**
   * Left out on a create: the next number of the company's customer series
   * (CA000123, CustomerService). Fixed once created.
   */
  public static final Field<Customer, String> CUSTOMER_NO = DEF.string(
      "customerNo", "customer_no", Customer::customerNo, Customer::setCustomerNo)
      .unique().immutable().maxLength(20).pattern("\\S(.*\\S)?");

  public static final Field<Customer, String> NAME = DEF.string(
      "name", "name", Customer::name, Customer::setName)
      .required().maxLength(100);

  public static final Field<Customer, String> CONTACT_NAME = DEF.string(
      "contactName", "contact_name", Customer::contactName, Customer::setContactName)
      .maxLength(100);

  public static final Field<Customer, String> EMAIL = DEF.string(
      "email", "email", Customer::email, Customer::setEmail)
      .maxLength(254).pattern("[^@\\s]+@[^@\\s]+\\.[^@\\s]+");

  public static final Field<Customer, String> PHONE = DEF.string(
      "phone", "phone", Customer::phone, Customer::setPhone)
      .maxLength(30).pattern("[0-9+()\\-. ]*(x|ext\\.? ?)?[0-9]*");

  public static final Field<Customer, String> ADDRESS_LINE1 = DEF.string(
      "addressLine1", "address_line1", Customer::addressLine1, Customer::setAddressLine1)
      .maxLength(100);

  public static final Field<Customer, String> ADDRESS_LINE2 = DEF.string(
      "addressLine2", "address_line2", Customer::addressLine2, Customer::setAddressLine2)
      .maxLength(100);

  public static final Field<Customer, String> CITY = DEF.string(
      "city", "city", Customer::city, Customer::setCity)
      .maxLength(50);

  /** ISO 3166-2 without the country: QC, ON; checked against the country by CustomerService. */
  public static final Field<Customer, String> PROVINCE_CODE = DEF.string(
      "provinceCode", "province_code", Customer::provinceCode, Customer::setProvinceCode)
      .maxLength(3).pattern("[A-Z0-9]{1,3}");

  public static final Field<Customer, String> POSTAL_CODE = DEF.string(
      "postalCode", "postal_code", Customer::postalCode, Customer::setPostalCode)
      .maxLength(20);

  public static final Field<Customer, String> COUNTRY_CODE = DEF.string(
      "countryCode", "country_code", Customer::countryCode, Customer::setCountryCode)
      .required().maxLength(2).pattern(AddressRules.COUNTRY_PATTERN);

  public static final Field<Customer, Long> CURRENCY_ID = DEF.integer(
      "currencyId", "currency_id", Customer::currencyId, Customer::setCurrencyId)
      .required();

  /** Null: the company's default language. */
  public static final Field<Customer, String> LANGUAGE = DEF.string(
      "language", "language", Customer::language, Customer::setLanguage)
      .pattern(LANGUAGE_PATTERN);

  /**
   * In the company's base currency; null: the customer doesn't buy on
   * account (§33.15 step 7). 0 is an account with no credit.
   */
  public static final Field<Customer, BigDecimal> CREDIT_LIMIT = DEF.amount(
      "creditLimit", "credit_limit", Customer::creditLimit, Customer::setCreditLimit)
      .min("0");

  /** Payment terms in net days; null: the company's default (the sales setup's). */
  public static final Field<Customer, Long> PAYMENT_DAYS = DEF.integer(
      "paymentDays", "payment_days", Customer::paymentDays, Customer::setPaymentDays)
      .min("0").max("365");

  /**
   * The customer's tax exemption on file (§19.7): a tax exemption type's
   * code. Every new document for them takes it, with its number, until it
   * expires.
   */
  public static final Field<Customer, String> TAX_EXEMPTION_CODE = DEF.string(
      "taxExemptionCode", "tax_exemption_code", Customer::taxExemptionCode, Customer::setTaxExemptionCode)
      .maxLength(20);
  /** The certificate's number: a status card's registration number... */
  public static final Field<Customer, String> TAX_EXEMPTION_NUMBER = DEF.string(
      "taxExemptionNumber", "tax_exemption_number", Customer::taxExemptionNumber, Customer::setTaxExemptionNumber)
      .maxLength(50);
  /** The last day the exemption holds; null: no end. */
  public static final Field<Customer, LocalDate> TAX_EXEMPTION_EXPIRES = DEF.date(
      "taxExemptionExpires", "tax_exemption_expires", Customer::taxExemptionExpires,
      Customer::setTaxExemptionExpires);

  public static final Field<Customer, String> NOTES = DEF.string(
      "notes", "notes", Customer::notes, Customer::setNotes)
      .maxLength(2000);

  public static final Field<Customer, Boolean> IS_ENABLED = DEF.enabled(
      Customer::isEnabled, Customer::setEnabled);

  /** Filters and sorts like "currency.code". */
  public static final Relation<Customer, Currency> CURRENCY_REL = DEF.manyToOne(
      "currency", () -> Currency.DEF, "currency_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). credit_limit is DECIMAL(19, 4), entered in cents. */
  static {
    CREDIT_LIMIT.scale(2).money().rounded();
    NOTES.multiline();
    for (Field<Customer, ?> f : List.of(TAX_EXEMPTION_CODE, TAX_EXEMPTION_NUMBER, TAX_EXEMPTION_EXPIRES)) {
      f.quickEntry(false);
    }
    ADDRESS_LINE2.quickEntry(false);
    COUNTRY_CODE.defaultValue("CA");
    // a new customer's currency: the company's (CustomerService)
    DEF.subtitleField(NAME)
        .listColumns(CUSTOMER_NO, NAME, CITY, PHONE, EMAIL, IS_ENABLED)
        .defaultSort(SortKey.asc(CUSTOMER_NO));
  }

  private String customerNo;
  private String name;
  private String contactName;
  private String email;
  private String phone;
  private String addressLine1;
  private String addressLine2;
  private String city;
  private String provinceCode;
  private String postalCode;
  private String countryCode;
  private Long currencyId;
  private String language;
  private BigDecimal creditLimit;
  private Long paymentDays;
  private String taxExemptionCode;
  private String taxExemptionNumber;
  private LocalDate taxExemptionExpires;
  private String notes;
  private boolean enabled = true;

  public String customerNo() {
    return customerNo;
  }

  public void setCustomerNo(String customerNo) {
    this.customerNo = customerNo;
  }

  public String name() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public String contactName() {
    return contactName;
  }

  public void setContactName(String contactName) {
    this.contactName = contactName;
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

  public Long currencyId() {
    return currencyId;
  }

  public void setCurrencyId(Long currencyId) {
    this.currencyId = currencyId;
  }

  public String language() {
    return language;
  }

  public void setLanguage(String language) {
    this.language = language;
  }

  public BigDecimal creditLimit() {
    return creditLimit;
  }

  public void setCreditLimit(BigDecimal creditLimit) {
    this.creditLimit = creditLimit;
  }

  public Long paymentDays() {
    return paymentDays;
  }

  public void setPaymentDays(Long paymentDays) {
    this.paymentDays = paymentDays;
  }

  public String taxExemptionCode() {
    return taxExemptionCode;
  }

  public void setTaxExemptionCode(String taxExemptionCode) {
    this.taxExemptionCode = taxExemptionCode;
  }

  public String taxExemptionNumber() {
    return taxExemptionNumber;
  }

  public void setTaxExemptionNumber(String taxExemptionNumber) {
    this.taxExemptionNumber = taxExemptionNumber;
  }

  public LocalDate taxExemptionExpires() {
    return taxExemptionExpires;
  }

  public void setTaxExemptionExpires(LocalDate taxExemptionExpires) {
    this.taxExemptionExpires = taxExemptionExpires;
  }

  public String notes() {
    return notes;
  }

  public void setNotes(String notes) {
    this.notes = notes;
  }

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }
}
