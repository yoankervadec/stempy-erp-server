package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A place in a site where stock lives (locations, docs/ARCHITECTURE.md
 * §30.3): the stock room, the floor, the defective shelf. Every quantity
 * will be held at a location; a site's availability is the sum over its
 * sellable ones. LocationService adds the rules the fields can't say.
 */
public class Location extends StandardEntity {

  public static final EntityDefinition<Location> DEF = Entities.define("location", "locations", Location::new);

  /** Unique in the company (not only the site), deleted locations included: a code alone names a place. */
  public static final Field<Location, String> CODE = DEF.string(
      "code", "code", Location::code, Location::setCode)
      .required().unique().immutable().maxLength(20).pattern("\\S(.*\\S)?");

  public static final Field<Location, String> NAME = DEF.string(
      "name", "name", Location::name, Location::setName)
      .required().maxLength(100);

  /** Fixed once created: stock held here stays in its site. */
  public static final Field<Location, Long> SITE_ID = DEF.integer(
      "siteId", "site_id", Location::siteId, Location::setSiteId)
      .required().immutable();

  public static final Field<Location, LocationPurpose> PURPOSE = DEF.enumeration(
      "purpose", "purpose", LocationPurpose.class, Location::purpose, Location::setPurpose)
      .required();

  /**
   * Counts in the site's availability. Left out on a create: true for STOCK
   * and DISPLAY. Never true for DEFECTIVE or RECEIVING (LocationService).
   */
  public static final Field<Location, Boolean> IS_SELLABLE = DEF.bool(
      "isSellable", "is_sellable", Location::isSellable, Location::setSellable);

  /** Null: the company's policy. Left out on a create of a DEFECTIVE location: BLOCK. */
  public static final Field<Location, NegativeStockPolicy> NEGATIVE_POLICY = DEF.enumeration(
      "negativePolicy", "negative_policy", NegativeStockPolicy.class, Location::negativePolicy,
      Location::setNegativePolicy);

  public static final Field<Location, Boolean> IS_ENABLED = DEF.bool(
      "isEnabled", "is_enabled", Location::isEnabled, Location::setEnabled);

  /** Filters and sorts like "site.code". */
  public static final Relation<Location, Site> SITE_REL = DEF.manyToOne(
      "site", () -> Site.DEF, "site_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    PURPOSE.defaultValue(LocationPurpose.STOCK);
    IS_SELLABLE.defaultValue(true);
    IS_ENABLED.defaultValue(true);
    DEF.subtitleField(NAME)
        .listColumns(CODE, NAME, SITE_ID, PURPOSE, IS_SELLABLE, IS_ENABLED)
        .defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private Long siteId;
  private LocationPurpose purpose;
  private boolean sellable;
  private NegativeStockPolicy negativePolicy;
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

  public Long siteId() {
    return siteId;
  }

  public void setSiteId(Long siteId) {
    this.siteId = siteId;
  }

  public LocationPurpose purpose() {
    return purpose;
  }

  public void setPurpose(LocationPurpose purpose) {
    this.purpose = purpose;
  }

  public boolean isSellable() {
    return sellable;
  }

  public void setSellable(boolean sellable) {
    this.sellable = sellable;
  }

  public NegativeStockPolicy negativePolicy() {
    return negativePolicy;
  }

  public void setNegativePolicy(NegativeStockPolicy negativePolicy) {
    this.negativePolicy = negativePolicy;
  }

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }
}
