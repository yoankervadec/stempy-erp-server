package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindBarcodeUnitsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindBaseCurrencyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A product's rules (docs/ARCHITECTURE.md §23.9, §33.17), on the product and
 * its units as they would be saved:
 * <ul>
 * <li>a new product is priced in the company's base currency; its sales and
 * price units are its stock unit unless the body names others;</li>
 * <li>one inventory points at can't be deleted, and one that moved stock
 * keeps its type and its stock unit (§30.2);</li>
 * <li>the price unit is chosen when the product is created: its dated prices
 * are in it. When the stock unit is changed (before any stock), a sales or
 * price unit that was the stock unit follows it;</li>
 * <li>a unit row never names the stock unit (STOCK_UNIT) and names each unit
 * once (DUPLICATE_UNIT);</li>
 * <li>the sales unit is the stock unit or a sellable row, the price unit the
 * stock unit or any row (NOT_A_PRODUCT_UNIT, NOT_SELLABLE);</li>
 * <li>a unit a barcode of the product scans in stays a sellable unit of it
 * (UNIT_IN_USE);</li>
 * <li>the tax category is an enabled one (UNKNOWN_TAX_CATEGORY).</li>
 * </ul>
 * Lines (sales, credits, journals) keep their own copy of a conversion, so
 * changing or removing a row never changes a document.
 */
public class ProductService implements DocumentRules {

  static final String UNITS = Product.UNITS_REL.name();

  private final FindBaseCurrencyOperation findBaseCurrency;
  private final FindBarcodeUnitsOperation findBarcodeUnits;
  private final TaxApi taxes;
  private final ProductUsage usage;

  ProductService(FindBaseCurrencyOperation findBaseCurrency, FindBarcodeUnitsOperation findBarcodeUnits,
      TaxApi taxes, ProductUsage usage) {
    this.findBaseCurrency = findBaseCurrency;
    this.findBarcodeUnits = findBarcodeUnits;
    this.taxes = taxes;
    this.usage = usage;
  }

  /**
   * The price unit, once the product exists; the type and the stock unit
   * once it has moved stock (ItemsApi.addStockCheck).
   */
  @Override
  public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    if (!(row.get(Product.DEF.id().name()) instanceof Number id)) {
      return Set.of();
    }
    Set<String> locked = new LinkedHashSet<>();
    locked.add(Product.PRICE_UNIT_ID.name());
    if (usage.hasStock(uow, rc.companyId(), id.longValue())) {
      locked.add(Product.TYPE.name());
      locked.add(Product.UNIT_OF_MEASURE_ID.name());
    }
    return locked;
  }

  /** Not while something points at the product (ItemsApi.addUsageCheck): disable it instead. */
  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !(row.get(Product.DEF.id().name()) instanceof Number id)
        || !usage.isUsed(uow, rc.companyId(), id.longValue());
  }

  @Override
  public Map<String, Object> defaults(UnitOfWork uow, RequestContext rc) {
    return findBaseCurrency.execute(uow, rc.companyId())
        .<Map<String, Object>>map(id -> Map.of(Product.CURRENCY_ID.name(), id))
        .orElse(Map.of());
  }

  /**
   * The sales and price units: the stock unit when left out; on a change of
   * the stock unit, each one that was the stock unit follows it.
   */
  @Override
  public void calculate(UnitOfWork uow, RequestContext rc, Draft draft) {
    Object stock = draft.get(Product.UNIT_OF_MEASURE_ID.name());
    Object storedStock = draft.stored(Product.UNIT_OF_MEASURE_ID.name());
    boolean stockChanged = draft.id().isPresent() && storedStock != null && !Objects.equals(stock, storedStock);
    for (String field : new String[] {Product.SALES_UNIT_ID.name(), Product.PRICE_UNIT_ID.name()}) {
      Object unit = draft.get(field);
      if (unit == null
          || stockChanged && Objects.equals(unit, storedStock) && Objects.equals(draft.stored(field), storedStock)) {
        draft.set(field, stock);
      }
    }
  }

  @Override
  public void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    String taxField = Product.TAX_CATEGORY_CODE.name();
    if (draft.get(taxField) instanceof String code && !taxes.isCategory(uow, rc.companyId(), code)) {
      v.add(taxField, "UNKNOWN_TAX_CATEGORY", "no enabled tax category " + code, Validation.params("code", code));
    }
    if (!(draft.get(Product.UNIT_OF_MEASURE_ID.name()) instanceof Long stock)) {
      return; // REQUIRED, from the field's own check
    }
    Map<Long, Boolean> sellable = units(draft, stock, v);
    String sales = Product.SALES_UNIT_ID.name();
    if (draft.get(sales) instanceof Long unit) {
      if (!sellable.containsKey(unit)) {
        notAProductUnit(v, sales);
      } else if (!sellable.get(unit)) {
        v.add(sales, "NOT_SELLABLE", "this unit of the product isn't sellable");
      }
    }
    String price = Product.PRICE_UNIT_ID.name();
    if (draft.get(price) instanceof Long unit && !sellable.containsKey(unit)) {
      notAProductUnit(v, price);
    }
    if (draft.id().isPresent()) {
      for (ItemRepository.BarcodeUnit b : findBarcodeUnits.execute(uow,
          new FindBarcodeUnitsOperation.Input(rc.companyId(), draft.id().get()))) {
        if (!Boolean.TRUE.equals(sellable.get(b.unitOfMeasureId()))) {
          v.add(UNITS, "UNIT_IN_USE", "barcode " + b.barcode() + " scans in a unit the product would no longer sell in",
              Validation.params("barcode", b.barcode()));
        }
      }
    }
  }

  /**
   * The product's units as they would be saved, each with whether it is
   * sellable: the stock unit (always), then each row; a row naming the stock
   * unit or a unit already named is reported, not counted.
   */
  private static Map<Long, Boolean> units(Draft draft, long stock, Validation v) {
    Map<Long, Boolean> out = new LinkedHashMap<>();
    out.put(stock, true);
    String unitField = ProductUnit.UNIT_OF_MEASURE_ID.name();
    for (int i = 0; i < draft.size(UNITS); i++) {
      if (!(draft.get(UNITS, i, unitField) instanceof Long unit)) {
        continue; // REQUIRED
      }
      String at = UNITS + "[" + i + "]." + unitField;
      if (unit == stock) {
        v.add(at, "STOCK_UNIT", "is the product's stock unit, whose ratio is 1 = 1");
      } else if (out.containsKey(unit)) {
        v.add(at, "DUPLICATE_UNIT", "is listed already");
      } else {
        out.put(unit, !Boolean.FALSE.equals(draft.get(UNITS, i, ProductUnit.IS_SELLABLE.name())));
      }
    }
    return out;
  }

  private static void notAProductUnit(Validation v, String field) {
    v.add(field, "NOT_A_PRODUCT_UNIT", "neither the stock unit nor one of the product's units");
  }
}
