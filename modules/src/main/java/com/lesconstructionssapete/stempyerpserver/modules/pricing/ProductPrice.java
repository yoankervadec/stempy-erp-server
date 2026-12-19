package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;

/**
 * A dated price (docs/ARCHITECTURE.md §32.2), for the generic reads only: the
 * price history list and the product's FactBox. Written by postings (a new
 * product, an applied price change), never edited. Its currency is the
 * product's, read through the product relation; its unit, the product's
 * price unit (§33.17), is written with it.
 */
public final class ProductPrice {

  public static final EntityDefinition<ProductPrice> DEF = EntityDefinition.of("productPrice", "product_prices",
      ProductPrice::new);

  public static final Field<ProductPrice, Long> ID = DEF.id("id", p -> p.id, (p, v) -> p.id = v);
  public static final Field<ProductPrice, Long> COMPANY_ID = DEF.companyId(p -> p.companyId,
      (p, v) -> p.companyId = v);
  public static final Field<ProductPrice, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      p -> p.productId, (p, v) -> p.productId = v).readOnly();
  public static final Field<ProductPrice, PriceType> PRICE_TYPE = DEF.enumeration("priceType", "price_type",
      PriceType.class, p -> p.priceType, (p, v) -> p.priceType = v).readOnly();
  public static final Field<ProductPrice, BigDecimal> UNIT_PRICE = DEF.unitPrice("unitPrice", "unit_price",
      p -> p.unitPrice, (p, v) -> p.unitPrice = v).readOnly().scale(4);
  /** The unit the price is per: the product's price unit when it was written. */
  public static final Field<ProductPrice, Long> PRICE_UNIT_ID = DEF.integer("priceUnitId", "price_unit_id",
      p -> p.priceUnitId, (p, v) -> p.priceUnitId = v).readOnly();
  public static final Field<ProductPrice, LocalDate> STARTS_ON = DEF.date("startsOn", "starts_on",
      p -> p.startsOn, (p, v) -> p.startsOn = v).readOnly();
  public static final Field<ProductPrice, LocalDate> ENDS_ON = DEF.date("endsOn", "ends_on", p -> p.endsOn,
      (p, v) -> p.endsOn = v).readOnly();
  public static final Field<ProductPrice, PriceSource> SOURCE_TYPE = DEF.enumeration("sourceType", "source_type",
      PriceSource.class, p -> p.sourceType, (p, v) -> p.sourceType = v).readOnly();
  public static final Field<ProductPrice, Long> SOURCE_ID = DEF.integer("sourceId", "source_id", p -> p.sourceId,
      (p, v) -> p.sourceId = v).readOnly();
  public static final Field<ProductPrice, Instant> CREATED_AT = DEF.instant("createdAt", "created_at",
      p -> p.createdAt, (p, v) -> p.createdAt = v).readOnly();
  public static final Field<ProductPrice, Long> CREATED_BY = DEF.integer("createdBy", "created_by",
      p -> p.createdBy, (p, v) -> p.createdBy = v).readOnly();

  public static final Relation<ProductPrice, Product> PRODUCT_REL = DEF.manyToOne("product", () -> Product.DEF,
      "product_id");
  public static final Relation<ProductPrice, UnitOfMeasure> PRICE_UNIT_REL = DEF.manyToOne("priceUnit",
      () -> UnitOfMeasure.DEF, "price_unit_id");
  public static final Relation<ProductPrice, User> CREATED_BY_REL = DEF.manyToOne("createdByUser", () -> User.DEF,
      "created_by");

  static {
    UNIT_PRICE.money(PRODUCT_REL, Product.CURRENCY_ID);
    CREATED_BY.references(() -> User.DEF);
    SOURCE_ID.references(() -> PriceChange.DEF);
    DEF.titleField(STARTS_ON)
        .listColumns(PRODUCT_ID, PRICE_TYPE, UNIT_PRICE, PRICE_UNIT_ID, STARTS_ON, ENDS_ON, SOURCE_TYPE, SOURCE_ID)
        .defaultSort(SortKey.desc(STARTS_ON), SortKey.desc(ID));
  }

  private Long id;
  private Long companyId;
  private Long productId;
  private PriceType priceType;
  private BigDecimal unitPrice;
  private Long priceUnitId;
  private LocalDate startsOn;
  private LocalDate endsOn;
  private PriceSource sourceType;
  private Long sourceId;
  private Instant createdAt;
  private Long createdBy;
}
