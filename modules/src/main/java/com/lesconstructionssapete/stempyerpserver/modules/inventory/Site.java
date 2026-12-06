package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import com.lesconstructionssapete.stempyerpserver.modules.common.AddressRules;
import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A store or a warehouse (sites, docs/ARCHITECTURE.md §30.3): a place that
 * holds locations, and the address its sales are taxed at. A POS store is a
 * site of kind STORE. SiteService adds the rules the fields can't say.
 */
public class Site extends StandardEntity {

  public static final EntityDefinition<Site> DEF = Entities.define("site", "sites", Site::new);

  /** Unique in the company, deleted sites included; fixed once created. */
  public static final Field<Site, String> CODE = DEF.string(
      "code", "code", Site::code, Site::setCode)
      .required().unique().immutable().maxLength(20).pattern("\\S(.*\\S)?");

  public static final Field<Site, String> NAME = DEF.string(
      "name", "name", Site::name, Site::setName)
      .required().maxLength(100);

  public static final Field<Site, SiteKind> KIND = DEF.enumeration(
      "kind", "kind", SiteKind.class, Site::kind, Site::setKind)
      .required();

  public static final Field<Site, String> ADDRESS_LINE1 = DEF.string(
      "addressLine1", "address_line1", Site::addressLine1, Site::setAddressLine1)
      .maxLength(100);

  public static final Field<Site, String> ADDRESS_LINE2 = DEF.string(
      "addressLine2", "address_line2", Site::addressLine2, Site::setAddressLine2)
      .maxLength(100);

  public static final Field<Site, String> CITY = DEF.string(
      "city", "city", Site::city, Site::setCity)
      .maxLength(50);

  /** ISO 3166-2 without the country: QC, ON; checked against the country by SiteService. */
  public static final Field<Site, String> PROVINCE_CODE = DEF.string(
      "provinceCode", "province_code", Site::provinceCode, Site::setProvinceCode)
      .maxLength(3).pattern("[A-Z0-9]{1,3}");

  public static final Field<Site, String> POSTAL_CODE = DEF.string(
      "postalCode", "postal_code", Site::postalCode, Site::setPostalCode)
      .maxLength(20);

  public static final Field<Site, String> COUNTRY_CODE = DEF.string(
      "countryCode", "country_code", Site::countryCode, Site::setCountryCode)
      .required().maxLength(2).pattern(AddressRules.COUNTRY_PATTERN);

  /**
   * Where a sale or receipt at this site goes when its line names no
   * location: an enabled location of this site (SiteService). Null until the
   * site has locations.
   */
  public static final Field<Site, Long> DEFAULT_LOCATION_ID = DEF.integer(
      "defaultLocationId", "default_location_id", Site::defaultLocationId, Site::setDefaultLocationId);

  public static final Field<Site, Boolean> IS_ENABLED = DEF.bool(
      "isEnabled", "is_enabled", Site::isEnabled, Site::setEnabled);

  /** Filters and sorts like "defaultLocation.code". */
  public static final Relation<Site, Location> DEFAULT_LOCATION_REL = DEF.manyToOne(
      "defaultLocation", () -> Location.DEF, "default_location_id");

  /** The site's locations, shown on its page. */
  public static final Relation<Site, Location> LOCATIONS_REL = DEF.oneToMany(
      "locations", () -> Location.DEF, "site_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    KIND.defaultValue(SiteKind.STORE);
    COUNTRY_CODE.defaultValue("CA");
    IS_ENABLED.defaultValue(true);
    ADDRESS_LINE2.quickEntry(false);
    DEF.subtitleField(NAME)
        .listColumns(CODE, NAME, KIND, CITY, DEFAULT_LOCATION_ID, IS_ENABLED)
        .defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private SiteKind kind;
  private String addressLine1;
  private String addressLine2;
  private String city;
  private String provinceCode;
  private String postalCode;
  private String countryCode;
  private Long defaultLocationId;
  private boolean enabled = true;

  public String code() {
    return code;
  }

  public void setCode(String code) {
    this.code = code;
  }

  public String name() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public SiteKind kind() {
    return kind;
  }

  public void setKind(SiteKind kind) {
    this.kind = kind;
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

  public Long defaultLocationId() {
    return defaultLocationId;
  }

  public void setDefaultLocationId(Long defaultLocationId) {
    this.defaultLocationId = defaultLocationId;
  }

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }
}
