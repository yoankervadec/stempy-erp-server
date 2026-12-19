package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.Currency;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitOfMeasure;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A price change's line (docs/ARCHITECTURE.md §32.4): one product's new
 * regular price, in the product's currency and per its price unit (§33.17).
 * Everything but the product and the new price is computed: the price unit,
 * the price it replaces (as things stand while a draft, as it was once
 * applied), the change in percent, the product's cost (per its stock unit)
 * and the margin at the new price (against the cost per the price unit).
 */
public final class PriceChangeLine extends StandardEntity {

  public static final EntityDefinition<PriceChangeLine> DEF = Entities.define("priceChangeLine",
      "price_change_lines", PriceChangeLine::new);

  public static final Field<PriceChangeLine, Long> CHANGE_ID = DEF.integer("changeId", "change_id",
      l -> l.changeId, (l, v) -> l.changeId = v).required().immutable();
  public static final Field<PriceChangeLine, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly();
  public static final Field<PriceChangeLine, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      l -> l.productId, (l, v) -> l.productId = v).required();
  public static final Field<PriceChangeLine, Long> CURRENCY_ID = DEF.integer("currencyId", "currency_id",
      l -> l.currencyId, (l, v) -> l.currencyId = v).readOnly();
  /** The unit every price of the line is per: the product's price unit (§33.17), fixed once it exists. */
  public static final Field<PriceChangeLine, Long> PRICE_UNIT_ID = DEF.integer("priceUnitId", "price_unit_id",
      l -> l.priceUnitId, (l, v) -> l.priceUnitId = v).readOnly();
  public static final Field<PriceChangeLine, BigDecimal> CURRENT_PRICE = DEF.unitPrice("currentPrice",
      "current_price", l -> l.currentPrice, (l, v) -> l.currentPrice = v).readOnly();
  public static final Field<PriceChangeLine, BigDecimal> NEW_PRICE = DEF.unitPrice("newPrice", "new_price",
      l -> l.newPrice, (l, v) -> l.newPrice = v).required().min("0").scale(4);
  public static final Field<PriceChangeLine, BigDecimal> CHANGE_PERCENT = DEF.percent("changePercent",
      "change_percent", l -> l.changePercent, (l, v) -> l.changePercent = v).readOnly().scale(2);
  /** The product's cost per its stock unit, as the product holds it. */
  public static final Field<PriceChangeLine, BigDecimal> UNIT_COST = DEF.unitCost("unitCost", "unit_cost",
      l -> l.unitCost, (l, v) -> l.unitCost = v).readOnly().scale(6).readPermission(ItemsApi.COST_READ);
  public static final Field<PriceChangeLine, BigDecimal> MARGIN_PERCENT = DEF.percent("marginPercent",
      "margin_percent", l -> l.marginPercent, (l, v) -> l.marginPercent = v).readOnly().scale(2)
      .readPermission(ItemsApi.COST_READ);

  public static final Relation<PriceChangeLine, PriceChange> CHANGE_REL = DEF.manyToOne("change",
      () -> PriceChange.DEF, "change_id");
  public static final Relation<PriceChangeLine, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<PriceChangeLine, Currency> CURRENCY_REL = DEF.manyToOne("currency",
      () -> Currency.DEF, "currency_id");
  public static final Relation<PriceChangeLine, UnitOfMeasure> PRICE_UNIT_REL = DEF.manyToOne("priceUnit",
      () -> UnitOfMeasure.DEF, "price_unit_id");

  /** Prices in the line's (the product's) currency, the cost in the base currency; lines in their position. */
  static {
    CURRENT_PRICE.scale(4).money(CURRENCY_ID);
    NEW_PRICE.money(CURRENCY_ID);
    UNIT_COST.money();
    DEF.listColumns(LINE_NO, PRODUCT_ID, PRICE_UNIT_ID, CURRENT_PRICE, NEW_PRICE, CHANGE_PERCENT, MARGIN_PERCENT)
        .defaultSort(SortKey.asc(LINE_NO));
  }

  private Long changeId;
  private Long lineNo;
  private Long productId;
  private Long currencyId;
  private Long priceUnitId;
  private BigDecimal currentPrice;
  private BigDecimal newPrice;
  private BigDecimal changePercent;
  private BigDecimal unitCost;
  private BigDecimal marginPercent;
}
