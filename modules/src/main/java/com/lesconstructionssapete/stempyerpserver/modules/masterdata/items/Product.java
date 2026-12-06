package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.Currency;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

public class Product extends StandardEntity {

  private String productNo;
  private String name;
  private Long unitOfMeasureId;
  private BigDecimal unitAmount;
  private Long currencyId;
  private Long productCategoryId;
  private String taxCategoryCode;
  private ProductType type;
  private CostingMethod costingMethod;
  private BigDecimal unitCost;
  private Long leadTimeDays;
  private LocalDate expectedRestockDate;
  private boolean isEnabled;

  public static final EntityDefinition<Product> DEF = Entities.define(
      "product", "products", Product::new);

  public static final Field<Product, String> PRODUCT_NO = DEF.string(
      "productNo", "product_no", Product::productNo, Product::setProductNo)
      .required().unique().maxLength(50);

  public static final Field<Product, String> NAME = DEF.string(
      "name", "name", Product::name, Product::setName)
      .required().maxLength(255);

  public static final Field<Product, Long> UNIT_OF_MEASURE_ID = DEF.integer(
      "unitOfMeasureId", "unit_of_measure_id", Product::unitOfMeasureId, Product::setUnitOfMeasureId)
      .required();

  public static final Field<Product, BigDecimal> UNIT_AMOUNT = DEF.decimal(
      "unitAmount", "unit_amount", Product::unitAmount, Product::setUnitAmount)
      .required().min("0");

  public static final Field<Product, Long> CURRENCY_ID = DEF.integer(
      "currencyId", "currency_id", Product::currencyId, Product::setCurrencyId)
      .required();

  public static final Field<Product, Long> PRODUCT_CATEGORY_ID = DEF.integer(
      "productCategoryId", "product_category_id", Product::productCategoryId, Product::setProductCategoryId)
      .required();

  /**
   * The tax category its sales lines start from (docs/ARCHITECTURE.md §28.3):
   * an enabled tax_categories code, checked by ProductService. The database
   * default, STANDARD, when a create leaves it out.
   */
  public static final Field<Product, String> TAX_CATEGORY_CODE = DEF.string(
      "taxCategoryCode", "tax_category_code", Product::taxCategoryCode, Product::setTaxCategoryCode)
      .maxLength(50);

  /** Only INVENTORY products have stock (docs/ARCHITECTURE.md §30.2). The database default, INVENTORY. */
  public static final Field<Product, ProductType> TYPE = DEF.enumeration(
      "type", "type", ProductType.class, Product::type, Product::setType);

  /** AVERAGE only for now (§30.7). The database default, AVERAGE. */
  public static final Field<Product, CostingMethod> COSTING_METHOD = DEF.enumeration(
      "costingMethod", "costing_method", CostingMethod.class, Product::costingMethod, Product::setCostingMethod);

  /**
   * The fallback cost, in the base currency, 6 decimals: what a sale costs at
   * a location that never had stock (§30.7). Null: none, and such a sale is
   * refused rather than costed at zero.
   */
  public static final Field<Product, BigDecimal> UNIT_COST = DEF.decimal(
      "unitCost", "unit_cost", Product::unitCost, Product::setUnitCost)
      .min("0");

  /** Days to get more, for the ETA of an unavailable product (§30.6). */
  public static final Field<Product, Long> LEAD_TIME_DAYS = DEF.integer(
      "leadTimeDays", "lead_time_days", Product::leadTimeDays, Product::setLeadTimeDays)
      .min("0").max("3650");

  /** The restock date the user was told, for the ETA (§30.6); ignored once past. */
  public static final Field<Product, LocalDate> EXPECTED_RESTOCK_DATE = DEF.date(
      "expectedRestockDate", "expected_restock_date", Product::expectedRestockDate,
      Product::setExpectedRestockDate);

  /** The unit the product is sold in; filters like "unitOfMeasure.code". */
  public static final Relation<Product, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");

  /** The currency of unitAmount; filters like "currency.code". */
  public static final Relation<Product, Currency> CURRENCY_REL = DEF.manyToOne(
      "currency", () -> Currency.DEF, "currency_id");

  /** Lets clients filter and sort on the category, e.g. "category.code". */
  public static final Relation<Product, ProductCategory> CATEGORY_REL = DEF.manyToOne(
      "category", () -> ProductCategory.DEF, "product_category_id");

  public static final Field<Product, Boolean> IS_ENABLED = DEF.bool(
      "isEnabled", "is_enabled", Product::isEnabled, Product::setEnabled);

  /** UI hints (docs/ARCHITECTURE.md §23.4). unit_amount is DECIMAL(19, 4). */
  static {
    UNIT_AMOUNT.scale(4).money(CURRENCY_ID);
    UNIT_COST.scale(6).money();
    IS_ENABLED.defaultValue(true);
    TYPE.defaultValue(ProductType.INVENTORY);
    COSTING_METHOD.defaultValue(CostingMethod.AVERAGE);
    TAX_CATEGORY_CODE.defaultValue("STANDARD"); // a new product's currency: the company's (ProductService)
    DEF.subtitleField(NAME)
        .listColumns(PRODUCT_NO, NAME, TYPE, PRODUCT_CATEGORY_ID, UNIT_AMOUNT, IS_ENABLED)
        .defaultSort(SortKey.asc(PRODUCT_NO));
  }

  public ProductType type() {
    return type;
  }

  public void setType(ProductType type) {
    this.type = type;
  }

  public CostingMethod costingMethod() {
    return costingMethod;
  }

  public void setCostingMethod(CostingMethod costingMethod) {
    this.costingMethod = costingMethod;
  }

  public BigDecimal unitCost() {
    return unitCost;
  }

  public void setUnitCost(BigDecimal unitCost) {
    this.unitCost = unitCost;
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

  public String taxCategoryCode() {
    return taxCategoryCode;
  }

  public void setTaxCategoryCode(String taxCategoryCode) {
    this.taxCategoryCode = taxCategoryCode;
  }

  public String productNo() {
    return productNo;
  }

  public void setProductNo(String productNo) {
    this.productNo = productNo;
  }

  public String name() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }

  public Long unitOfMeasureId() {
    return unitOfMeasureId;
  }

  public void setUnitOfMeasureId(Long unitOfMeasureId) {
    this.unitOfMeasureId = unitOfMeasureId;
  }

  public BigDecimal unitAmount() {
    return unitAmount;
  }

  public void setUnitAmount(BigDecimal unitAmount) {
    this.unitAmount = unitAmount;
  }

  public Long currencyId() {
    return currencyId;
  }

  public void setCurrencyId(Long currencyId) {
    this.currencyId = currencyId;
  }

  public Long productCategoryId() {
    return productCategoryId;
  }

  public void setProductCategoryId(Long productCategoryId) {
    this.productCategoryId = productCategoryId;
  }

  public boolean isEnabled() {
    return isEnabled;
  }

  public void setEnabled(boolean isEnabled) {
    this.isEnabled = isEnabled;
  }
}
