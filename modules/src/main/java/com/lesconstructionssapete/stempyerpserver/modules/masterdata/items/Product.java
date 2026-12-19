package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.math.BigDecimal;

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
  private Long salesUnitId;
  private Long priceUnitId;
  private BigDecimal unitAmount;
  private Long currencyId;
  private Long productCategoryId;
  private String taxCategoryCode;
  private ProductType type;
  private CostingMethod costingMethod;
  private BigDecimal unitCost;
  private boolean isEnabled;

  public static final EntityDefinition<Product> DEF = Entities.define(
      "product", "products", Product::new);

  public static final Field<Product, String> PRODUCT_NO = DEF.string(
      "productNo", "product_no", Product::productNo, Product::setProductNo)
      .required().unique().maxLength(50);

  public static final Field<Product, String> NAME = DEF.string(
      "name", "name", Product::name, Product::setName)
      .required().maxLength(255);

  /**
   * The stock unit (docs/ARCHITECTURE.md §33.17): what inventory counts,
   * costs and reserves in, and what every unit of the product converts to.
   * Fixed once the product has moved stock (ProductRules).
   */
  public static final Field<Product, Long> UNIT_OF_MEASURE_ID = DEF.integer(
      "unitOfMeasureId", "unit_of_measure_id", Product::unitOfMeasureId, Product::setUnitOfMeasureId)
      .required();

  /**
   * The unit a search, or a barcode without a unit, puts on a sales line:
   * the stock unit or a sellable one of {@code units}. The stock unit when a
   * create leaves it out (ProductRules).
   */
  public static final Field<Product, Long> SALES_UNIT_ID = DEF.integer(
      "salesUnitId", "sales_unit_id", Product::salesUnitId, Product::setSalesUnitId)
      .required();

  /**
   * The unit every price of the product is in (its dated prices, price
   * changes, unitAmount): the stock unit or one of {@code units}. Chosen
   * when the product is created, the stock unit when left out; afterwards it
   * only follows the stock unit when that is changed (ProductRules).
   */
  public static final Field<Product, Long> PRICE_UNIT_ID = DEF.integer(
      "priceUnitId", "price_unit_id", Product::priceUnitId, Product::setPriceUnitId)
      .required();

  /**
   * The current regular price (docs/ARCHITECTURE.md §32.1): given when the
   * product is created (its first dated price), then changed only by price
   * changes (§32.4), which keep it equal to today's regular price. Documents
   * ask PricingApi for the price on their date. Per one of the price unit.
   */
  public static final Field<Product, BigDecimal> UNIT_AMOUNT = DEF.unitPrice(
      "unitAmount", "unit_amount", Product::unitAmount, Product::setUnitAmount)
      .required().min("0").immutable();

  /** The currency of every price of the product (§32.1): set when it is created, never changed. */
  public static final Field<Product, Long> CURRENCY_ID = DEF.integer(
      "currencyId", "currency_id", Product::currencyId, Product::setCurrencyId)
      .required().immutable();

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
  public static final Field<Product, BigDecimal> UNIT_COST = DEF.unitCost(
      "unitCost", "unit_cost", Product::unitCost, Product::setUnitCost)
      .min("0").readPermission(ItemsApi.COST_READ);

  /** The stock unit; filters like "unitOfMeasure.code". */
  public static final Relation<Product, UnitOfMeasure> UNIT_OF_MEASURE_REL = DEF.manyToOne(
      "unitOfMeasure", () -> UnitOfMeasure.DEF, "unit_of_measure_id");

  /** Filters like "salesUnit.code". */
  public static final Relation<Product, UnitOfMeasure> SALES_UNIT_REL = DEF.manyToOne(
      "salesUnit", () -> UnitOfMeasure.DEF, "sales_unit_id");

  /** Filters like "priceUnit.code". */
  public static final Relation<Product, UnitOfMeasure> PRICE_UNIT_REL = DEF.manyToOne(
      "priceUnit", () -> UnitOfMeasure.DEF, "price_unit_id");

  /** Its other units and their conversions (docs/ARCHITECTURE.md §33.17), saved with the product. */
  public static final Relation<Product, ProductUnit> UNITS_REL = DEF.oneToMany(
      "units", () -> ProductUnit.DEF, "product_id");

  /** The currency of unitAmount; filters like "currency.code". */
  public static final Relation<Product, Currency> CURRENCY_REL = DEF.manyToOne(
      "currency", () -> Currency.DEF, "currency_id");

  /** Lets clients filter and sort on the category, e.g. "category.code". */
  public static final Relation<Product, ProductCategory> CATEGORY_REL = DEF.manyToOne(
      "category", () -> ProductCategory.DEF, "product_category_id");

  /** Its barcodes (docs/ARCHITECTURE.md §32.8), shown on the product's page. */
  public static final Relation<Product, ProductBarcode> BARCODES_REL = DEF.oneToMany(
      "barcodes", () -> ProductBarcode.DEF, "product_id");

  public static final Field<Product, Boolean> IS_ENABLED = DEF.enabled(
      Product::isEnabled, Product::setEnabled);

  /** UI hints (docs/ARCHITECTURE.md §23.4). unit_amount is DECIMAL(19, 4). */
  static {
    UNIT_AMOUNT.scale(4).money(CURRENCY_ID);
    UNIT_COST.scale(6).money();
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

  public Long salesUnitId() {
    return salesUnitId;
  }

  public void setSalesUnitId(Long salesUnitId) {
    this.salesUnitId = salesUnitId;
  }

  public Long priceUnitId() {
    return priceUnitId;
  }

  public void setPriceUnitId(Long priceUnitId) {
    this.priceUnitId = priceUnitId;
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
