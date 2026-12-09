package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * How an INVENTORY product is replenished at one site (product_sites,
 * docs/ARCHITECTURE.md §30.13): bought, or transferred from another site; its
 * lead time there; the restock date told for it. What the ETA of the product
 * at that site reads (§30.6). At most one live row per (product, site); no row:
 * no lead time there. ProductSiteService adds the rules the fields can't say.
 */
public class ProductSite extends StandardEntity {

  public static final EntityDefinition<ProductSite> DEF = Entities.define(
      "productSite", "product_sites", ProductSite::new);

  public static final Field<ProductSite, Long> PRODUCT_ID = DEF.integer(
      "productId", "product_id", ProductSite::productId, ProductSite::setProductId)
      .required().immutable();

  public static final Field<ProductSite, Long> SITE_ID = DEF.integer(
      "siteId", "site_id", ProductSite::siteId, ProductSite::setSiteId)
      .required().immutable();

  public static final Field<ProductSite, Replenishment> REPLENISHMENT = DEF.enumeration(
      "replenishment", "replenishment", Replenishment.class, ProductSite::replenishment,
      ProductSite::setReplenishment);

  /** The site a TRANSFER comes from; null for a PURCHASE. Never the site itself, never a cycle. */
  public static final Field<ProductSite, Long> REPLENISHED_FROM_SITE_ID = DEF.integer(
      "replenishedFromSiteId", "replenished_from_site_id", ProductSite::replenishedFromSiteId,
      ProductSite::setReplenishedFromSiteId);

  /** Days to get more here: the vendor's for a purchase, the trip's for a transfer. Null: unknown. */
  public static final Field<ProductSite, Long> LEAD_TIME_DAYS = DEF.integer(
      "leadTimeDays", "lead_time_days", ProductSite::leadTimeDays, ProductSite::setLeadTimeDays)
      .min("0").max("3650");

  /** The restock date the user was told for this site; ignored once past. */
  public static final Field<ProductSite, LocalDate> EXPECTED_RESTOCK_DATE = DEF.date(
      "expectedRestockDate", "expected_restock_date", ProductSite::expectedRestockDate,
      ProductSite::setExpectedRestockDate);

  /** Filters and sorts like "product.productNo". */
  public static final Relation<ProductSite, Product> PRODUCT_REL = DEF.manyToOne(
      "product", () -> Product.DEF, "product_id");

  /** Filters and sorts like "site.code". */
  public static final Relation<ProductSite, Site> SITE_REL = DEF.manyToOne(
      "site", () -> Site.DEF, "site_id");

  /** Filters and sorts like "replenishedFromSite.code". */
  public static final Relation<ProductSite, Site> REPLENISHED_FROM_SITE_REL = DEF.manyToOne(
      "replenishedFromSite", () -> Site.DEF, "replenished_from_site_id");

  public static final Field<ProductSite, Boolean> IS_ENABLED = DEF.enabled(s -> s.isEnabled, (s, x) -> s.isEnabled = x);

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    REPLENISHMENT.defaultValue(Replenishment.PURCHASE);
    DEF.listColumns(PRODUCT_ID, SITE_ID, REPLENISHMENT, REPLENISHED_FROM_SITE_ID, LEAD_TIME_DAYS,
        EXPECTED_RESTOCK_DATE, IS_ENABLED)
        .defaultSort(SortKey.asc(PRODUCT_ID), SortKey.asc(SITE_ID));
  }

  private Long productId;
  private Long siteId;
  private Replenishment replenishment;
  private Long replenishedFromSiteId;
  private Long leadTimeDays;
  private LocalDate expectedRestockDate;
  private Boolean isEnabled;

  public Long productId() {
    return productId;
  }

  public void setProductId(Long productId) {
    this.productId = productId;
  }

  public Long siteId() {
    return siteId;
  }

  public void setSiteId(Long siteId) {
    this.siteId = siteId;
  }

  public Replenishment replenishment() {
    return replenishment;
  }

  public void setReplenishment(Replenishment replenishment) {
    this.replenishment = replenishment;
  }

  public Long replenishedFromSiteId() {
    return replenishedFromSiteId;
  }

  public void setReplenishedFromSiteId(Long replenishedFromSiteId) {
    this.replenishedFromSiteId = replenishedFromSiteId;
  }

  public Long leadTimeDays() {
    return leadTimeDays;
  }

  public void setLeadTimeDays(Long leadTimeDays) {
    this.leadTimeDays = leadTimeDays;
  }

  public LocalDate expectedRestockDate() {
    return expectedRestockDate;
  }

  public void setExpectedRestockDate(LocalDate expectedRestockDate) {
    this.expectedRestockDate = expectedRestockDate;
  }
}
