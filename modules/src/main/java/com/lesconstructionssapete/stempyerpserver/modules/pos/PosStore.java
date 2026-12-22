package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.DimensionValue;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Site;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A store that sells at registers (docs/ARCHITECTURE.md §33.2): a STORE site
 * with its POS policies, one per site. Its site's default location is where
 * cash and carry stock leaves from (PosStoreRules). A site without one is a
 * site no register sells from.
 */
public final class PosStore extends StandardEntity {

  public static final EntityDefinition<PosStore> DEF = Entities.define("posStore", "pos_stores", PosStore::new);

  public static final Field<PosStore, String> CODE = DEF.string("code", "code", s -> s.code,
      (s, v) -> s.code = v).required().unique().maxLength(20).pattern("\\S(.*\\S)?");
  public static final Field<PosStore, String> NAME = DEF.string("name", "name", s -> s.name,
      (s, v) -> s.name = v).required().maxLength(100);
  /** A STORE site with a default location; one store per site, never moved. */
  public static final Field<PosStore, Long> SITE_ID = DEF.integer("siteId", "site_id", s -> s.siteId,
      (s, v) -> s.siteId = v).required().unique().immutable();
  /** Who a cash and carry sale without a customer is invoiced to. */
  public static final Field<PosStore, Long> WALK_IN_CUSTOMER_ID = DEF.integer("walkInCustomerId",
      "walk_in_customer_id", s -> s.walkInCustomerId, (s, v) -> s.walkInCustomerId = v).required();
  /** Who a sale goes to when nothing else says (§33.11). */
  public static final Field<PosStore, Long> DEFAULT_SALES_STAFF_ID = DEF.integer("defaultSalesStaffId",
      "default_sales_staff_id", s -> s.defaultSalesStaffId, (s, v) -> s.defaultSalesStaffId = v);
  /** Returns with a receipt within this many days of the sale; later, an approval (§33.10). */
  public static final Field<PosStore, Long> RETURN_DAYS = DEF.integer("returnDays", "return_days",
      s -> s.returnDays, (s, v) -> s.returnDays = v).min("0").max("3650");
  /** A lower price refunded within this many days of the sale (§33.10). */
  public static final Field<PosStore, Long> PRICE_ADJUSTMENT_DAYS = DEF.integer("priceAdjustmentDays",
      "price_adjustment_days", s -> s.priceAdjustmentDays, (s, v) -> s.priceAdjustmentDays = v).min("0")
      .max("3650");
  /** A return without a receipt is credited at the lowest price of this many days before it (§33.10). */
  public static final Field<PosStore, Long> NO_RECEIPT_PRICE_DAYS = DEF.integer("noReceiptPriceDays",
      "no_receipt_price_days", s -> s.noReceiptPriceDays, (s, v) -> s.noReceiptPriceDays = v).min("0")
      .max("3650");
  /** The most one cheque may pay here, in the base currency; none: no limit (§33.5, §33.15 step 7c2). */
  public static final Field<PosStore, BigDecimal> CHEQUE_LIMIT = DEF.amount("chequeLimit", "cheque_limit",
      s -> s.chequeLimit, (s, v) -> s.chequeLimit = v).min("0");
  /** Of an order's or layaway's total; none: no minimum (§33.8). */
  public static final Field<PosStore, BigDecimal> MINIMUM_DEPOSIT_PERCENT = DEF.percent("minimumDepositPercent",
      "minimum_deposit_percent", s -> s.minimumDepositPercent, (s, v) -> s.minimumDepositPercent = v).scale(2)
      .min("0").max("100");
  public static final Field<PosStore, String> RECEIPT_HEADER_FR = DEF.string("receiptHeaderFr",
      "receipt_header_fr", s -> s.receiptHeaderFr, (s, v) -> s.receiptHeaderFr = v).maxLength(500);
  public static final Field<PosStore, String> RECEIPT_HEADER_EN = DEF.string("receiptHeaderEn",
      "receipt_header_en", s -> s.receiptHeaderEn, (s, v) -> s.receiptHeaderEn = v).maxLength(500);
  public static final Field<PosStore, String> RECEIPT_FOOTER_FR = DEF.string("receiptFooterFr",
      "receipt_footer_fr", s -> s.receiptFooterFr, (s, v) -> s.receiptFooterFr = v).maxLength(500);
  public static final Field<PosStore, String> RECEIPT_FOOTER_EN = DEF.string("receiptFooterEn",
      "receipt_footer_en", s -> s.receiptFooterEn, (s, v) -> s.receiptFooterEn = v).maxLength(500);
  /** The store's value of a dimension, put on every entry the POS posts for it (§22, §33.2). */
  public static final Field<PosStore, Long> GL_DIMENSION_VALUE_ID = DEF.integer("glDimensionValueId",
      "gl_dimension_value_id", s -> s.glDimensionValueId, (s, v) -> s.glDimensionValueId = v);
  public static final Field<PosStore, Boolean> IS_ENABLED = DEF.enabled(s -> s.isEnabled,
      (s, v) -> s.isEnabled = v);

  public static final Relation<PosStore, Site> SITE_REL = DEF.manyToOne("site", () -> Site.DEF, "site_id");
  public static final Relation<PosStore, Customer> WALK_IN_CUSTOMER_REL = DEF.manyToOne("walkInCustomer",
      () -> Customer.DEF, "walk_in_customer_id");
  public static final Relation<PosStore, Employee> DEFAULT_SALES_STAFF_REL = DEF.manyToOne("defaultSalesStaff",
      () -> Employee.DEF, "default_sales_staff_id");
  public static final Relation<PosStore, DimensionValue> GL_DIMENSION_VALUE_REL = DEF.manyToOne(
      "glDimensionValue", () -> DimensionValue.DEF, "gl_dimension_value_id");

  /** UI hints and defaults (docs/ARCHITECTURE.md §23.4): the policies' placeholders of §33.16. */
  static {
    RETURN_DAYS.defaultValue(30L);
    PRICE_ADJUSTMENT_DAYS.defaultValue(14L);
    NO_RECEIPT_PRICE_DAYS.defaultValue(90L);
    CHEQUE_LIMIT.scale(2).money().rounded();
    for (Field<PosStore, String> f : java.util.List.of(RECEIPT_HEADER_FR, RECEIPT_HEADER_EN, RECEIPT_FOOTER_FR,
        RECEIPT_FOOTER_EN)) {
      f.multiline().quickEntry(false);
    }
    DEF.subtitleField(NAME).listColumns(CODE, NAME, SITE_ID, WALK_IN_CUSTOMER_ID, IS_ENABLED)
        .defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private Long siteId;
  private Long walkInCustomerId;
  private Long defaultSalesStaffId;
  private Long returnDays;
  private Long priceAdjustmentDays;
  private Long noReceiptPriceDays;
  private BigDecimal chequeLimit;
  private BigDecimal minimumDepositPercent;
  private String receiptHeaderFr;
  private String receiptHeaderEn;
  private String receiptFooterFr;
  private String receiptFooterEn;
  private Long glDimensionValueId;
  private Boolean isEnabled;
}
