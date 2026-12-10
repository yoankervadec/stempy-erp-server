package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindBaseCurrencyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The products' RecordRules (docs/ARCHITECTURE.md §23.9): a new product is
 * priced in the company's base currency; one inventory points at can't be
 * deleted, and one that moved stock keeps its type (§30.2). Products are
 * otherwise plain records, written by the generic routes.
 */
public class ProductService implements RecordRules {

  private final FindBaseCurrencyOperation findBaseCurrency;
  private final TaxApi taxes;
  private final ProductUsage usage;

  ProductService(FindBaseCurrencyOperation findBaseCurrency, TaxApi taxes, ProductUsage usage) {
    this.findBaseCurrency = findBaseCurrency;
    this.taxes = taxes;
    this.usage = usage;
  }

  /** Once it has moved stock (ItemsApi.addStockCheck), a product keeps its type. */
  @Override
  public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return row.get(Product.DEF.id().name()) instanceof Number id && usage.hasStock(uow, rc.companyId(), id.longValue())
        ? Set.of(Product.TYPE.name())
        : Set.of();
  }

  /** Not while something points at the product (ItemsApi.addUsageCheck): disable it instead. */
  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !(row.get(Product.DEF.id().name()) instanceof Number id)
        || !usage.isUsed(uow, rc.companyId(), id.longValue());
  }

  /** The tax category must be an enabled one (the foreign key is the backstop). */
  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    String field = Product.TAX_CATEGORY_CODE.name();
    if (record.get(field) instanceof String code && !taxes.isCategory(uow, rc.companyId(), code)) {
      v.add(field, "UNKNOWN_TAX_CATEGORY", "no enabled tax category " + code, Validation.params("code", code));
    }
  }

  @Override
  public Map<String, Object> defaults(UnitOfWork uow, RequestContext rc) {
    return findBaseCurrency.execute(uow, rc.companyId())
        .<Map<String, Object>>map(id -> Map.of(Product.CURRENCY_ID.name(), id))
        .orElse(Map.of());
  }
}
