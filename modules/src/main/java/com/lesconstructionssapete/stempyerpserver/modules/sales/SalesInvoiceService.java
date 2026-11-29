package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.RateTotal;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxLine;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxRequest;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxResult;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * A sales invoice's rules (docs/ARCHITECTURE.md §28.4), on the whole invoice
 * as it would be saved, on every save and POST .../calculate.
 *
 * <p>
 * calculate: fills what was left out (the customer's currency and place of
 * supply, a due date 30 days on, each line's description, unit, price and tax
 * category from its product), numbers the lines, computes the line amounts,
 * the taxes through TaxApi (per line and per kind) and the totals. Taxes it
 * can't compute are warnings on a draft (no place of supply, no tax rule):
 * the invoice saves with no tax, and posting refuses it.
 *
 * <p>
 * validate: at least one line, a due date not before the invoice date, an
 * enabled customer, enabled tax categories.
 *
 * <p>
 * A field is only filled when the draft has no value for it: leave it out of
 * the request to get the default (sending it as null is READ_ONLY, since the
 * server sets it).
 */
public class SalesInvoiceService implements DocumentRules {

  static final String LINES = SalesInvoice.LINES_REL.name();
  static final int DEFAULT_DAYS_DUE = 30;

  private static final Map<TaxKind, String> KIND_FIELDS = new EnumMap<>(TaxKind.class);

  static {
    KIND_FIELDS.put(TaxKind.GST, SalesInvoice.GST_AMOUNT.name());
    KIND_FIELDS.put(TaxKind.HST, SalesInvoice.HST_AMOUNT.name());
    KIND_FIELDS.put(TaxKind.QST, SalesInvoice.QST_AMOUNT.name());
    KIND_FIELDS.put(TaxKind.PST, SalesInvoice.PST_AMOUNT.name());
  }

  private final CustomersApi customers;
  private final ItemsApi items;
  private final TaxApi taxes;
  private final Clock clock;

  public SalesInvoiceService(CustomersApi customers, ItemsApi items, TaxApi taxes, Clock clock) {
    this.customers = customers;
    this.items = items;
    this.taxes = taxes;
    this.clock = clock;
  }

  // ---- record rules ----

  /** A new invoice is dated today (UTC: see §28.11). */
  @Override
  public Map<String, Object> defaults(UnitOfWork uow, RequestContext rc) {
    return Map.of(SalesInvoice.INVOICE_DATE.name(), LocalDate.now(clock));
  }

  @Override
  public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return posted(row) ? Set.of(RecordRules.ALL) : Set.of();
  }

  @Override
  public boolean canUpdate(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !posted(row);
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !posted(row);
  }

  static boolean posted(Map<String, Object> row) {
    return InvoiceStatus.POSTED.name().equals(String.valueOf(row.get(SalesInvoice.STATUS.name())));
  }

  // ---- calculate ----

  @Override
  public void calculate(UnitOfWork uow, RequestContext rc, Draft draft) {
    Optional<CustomerInfo> customer = customer(uow, rc, draft);
    fillHeader(draft, customer);
    Map<Long, ProductInfo> products = products(uow, rc, draft);
    for (int i = 0; i < draft.size(LINES); i++) {
      draft.set(LINES, i, SalesInvoiceLine.LINE_NO.name(), (long) i + 1);
      fillLine(draft, i, products);
    }

    Optional<Currency> currency = draft.currency(SalesInvoice.TOTAL.name());
    if (currency.isEmpty()) {
      return; // no customer or currency yet: nothing to compute
    }
    Money subtotal = Money.zero(currency.get());
    List<TaxLine> taxLines = new ArrayList<>();
    Map<String, Boolean> categories = new HashMap<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      BigDecimal quantity = draft.decimal(LINES, i, SalesInvoiceLine.QUANTITY.name());
      Money price = draft.money(LINES, i, SalesInvoiceLine.UNIT_PRICE.name());
      if (quantity == null || price == null) {
        continue;
      }
      Money amount = price.times(quantity).rounded();
      draft.set(LINES, i, SalesInvoiceLine.LINE_AMOUNT.name(), amount);
      draft.set(LINES, i, SalesInvoiceLine.TAX_AMOUNT.name(), Money.zero(currency.get()));
      subtotal = subtotal.plus(amount);
      if (draft.get(LINES, i, SalesInvoiceLine.TAX_CATEGORY_CODE.name()) instanceof String category
          && categories.computeIfAbsent(category, c -> taxes.isCategory(uow, c))) {
        taxLines.add(new TaxLine(String.valueOf(i), amount, category)); // an unknown one: validate says so
      }
    }

    Map<TaxKind, Money> byKind = new EnumMap<>(TaxKind.class);
    Money taxTotal = Money.zero(currency.get());
    Optional<TaxResult> result = taxes(uow, draft, currency.get(), taxLines);
    if (result.isPresent()) {
      taxTotal = result.get().taxTotal();
      for (RateTotal rate : result.get().rates()) {
        byKind.merge(rate.rate().kind(), rate.tax(), Money::plus);
      }
      result.get().lines().forEach(l -> draft.set(LINES, Integer.parseInt(l.key()),
          SalesInvoiceLine.TAX_AMOUNT.name(), l.taxTotal()));
    }
    Money zero = Money.zero(currency.get());
    KIND_FIELDS.forEach((kind, field) -> draft.set(field, byKind.getOrDefault(kind, zero)));
    draft.set(SalesInvoice.SUBTOTAL.name(), subtotal);
    draft.set(SalesInvoice.TAX_TOTAL.name(), taxTotal);
    draft.set(SalesInvoice.TOTAL.name(), subtotal.plus(taxTotal));
  }

  /** The customer's currency and place of supply, and the due date, where the draft has none. */
  private static void fillHeader(Draft draft, Optional<CustomerInfo> customer) {
    customer.ifPresent(c -> {
      if (draft.get(SalesInvoice.CURRENCY_ID.name()) == null) {
        draft.set(SalesInvoice.CURRENCY_ID.name(), c.currencyId());
      }
      if (draft.get(SalesInvoice.PLACE_OF_SUPPLY.name()) == null && "CA".equals(c.countryCode())
          && c.provinceCode() != null) {
        draft.set(SalesInvoice.PLACE_OF_SUPPLY.name(), "CA-" + c.provinceCode());
      }
    });
    if (draft.get(SalesInvoice.DUE_DATE.name()) == null
        && draft.get(SalesInvoice.INVOICE_DATE.name()) instanceof LocalDate date) {
      draft.set(SalesInvoice.DUE_DATE.name(), date.plusDays(DEFAULT_DAYS_DUE));
    }
  }

  /** A line's description, unit, tax category and price from its product, where the line has none. */
  private static void fillLine(Draft draft, int i, Map<Long, ProductInfo> products) {
    String at = LINES + "[" + i + "].";
    ProductInfo p = draft.get(LINES, i, SalesInvoiceLine.PRODUCT_ID.name()) instanceof Long id ? products.get(id)
        : null;
    if (p != null) {
      fill(draft, i, SalesInvoiceLine.DESCRIPTION.name(), p.name());
      fill(draft, i, SalesInvoiceLine.UNIT_OF_MEASURE_ID.name(), p.unitOfMeasureId());
      if (!p.isEnabled()) {
        draft.warn(at + SalesInvoiceLine.PRODUCT_ID.name(), "PRODUCT_DISABLED", "product " + p.productNo()
            + " is disabled", Map.of("productNo", p.productNo()));
      }
      if (draft.get(LINES, i, SalesInvoiceLine.UNIT_PRICE.name()) == null) {
        if (Long.valueOf(p.currencyId()).equals(draft.get(SalesInvoice.CURRENCY_ID.name()))) {
          draft.set(LINES, i, SalesInvoiceLine.UNIT_PRICE.name(), p.unitAmount());
        } else {
          draft.warn(at + SalesInvoiceLine.UNIT_PRICE.name(), "PRICE_IN_OTHER_CURRENCY", "product "
              + p.productNo() + " is priced in another currency: give the price", Map.of("productNo",
                  p.productNo()));
        }
      }
    }
    fill(draft, i, SalesInvoiceLine.TAX_CATEGORY_CODE.name(), p == null ? "STANDARD" : p.taxCategoryCode());
  }

  private static void fill(Draft draft, int i, String field, Object value) {
    if (draft.get(LINES, i, field) == null && value != null) {
      draft.set(LINES, i, field, value);
    }
  }

  /** The taxes, or empty with a warning when they can't be computed yet. */
  private Optional<TaxResult> taxes(UnitOfWork uow, Draft draft, Currency currency, List<TaxLine> lines) {
    String place = (String) draft.get(SalesInvoice.PLACE_OF_SUPPLY.name());
    if (!(draft.get(SalesInvoice.INVOICE_DATE.name()) instanceof LocalDate date) || lines.isEmpty()) {
      return Optional.empty();
    }
    if (place == null) {
      draft.warn(SalesInvoice.PLACE_OF_SUPPLY.name(), "PLACE_OF_SUPPLY_REQUIRED",
          "the place of supply is needed to calculate the taxes", Map.of());
      return Optional.empty();
    }
    try {
      return Optional.of(taxes.calculate(uow, new TaxRequest(date, place, currency, lines)));
    } catch (ConflictException e) {
      draft.warn(SalesInvoice.PLACE_OF_SUPPLY.name(), e.code(), e.getMessage(), e.params());
    } catch (ValidationFailedException e) {
      for (FieldError fe : e.fieldErrors()) {
        draft.warn(SalesInvoice.PLACE_OF_SUPPLY.name(), fe.code(), fe.message(), fe.params());
      }
    }
    return Optional.empty();
  }

  // ---- validate ----

  @Override
  public void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    if (draft.size(LINES) == 0) {
      v.add(LINES, "NO_LINES", "an invoice needs at least one line");
    }
    if (draft.get(SalesInvoice.INVOICE_DATE.name()) instanceof LocalDate invoiceDate
        && draft.get(SalesInvoice.DUE_DATE.name()) instanceof LocalDate dueDate && dueDate.isBefore(invoiceDate)) {
      v.add(SalesInvoice.DUE_DATE.name(), "DUE_BEFORE_INVOICE", "the due date is before the invoice date");
    }
    customer(uow, rc, draft).filter(c -> !c.isEnabled()).ifPresent(c -> v.add(SalesInvoice.CUSTOMER_ID.name(),
        "CUSTOMER_DISABLED", "customer " + c.customerNo() + " is disabled",
        Validation.params("customerNo", c.customerNo())));
    Map<String, Boolean> categories = new HashMap<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      if (draft.get(LINES, i, SalesInvoiceLine.TAX_CATEGORY_CODE.name()) instanceof String code
          && !categories.computeIfAbsent(code, c -> taxes.isCategory(uow, c))) {
        v.add(LINES + "[" + i + "]." + SalesInvoiceLine.TAX_CATEGORY_CODE.name(), "UNKNOWN_TAX_CATEGORY",
            "no enabled tax category " + code, Validation.params("code", code));
      }
    }
  }

  // ---- lookups ----

  private Optional<CustomerInfo> customer(UnitOfWork uow, RequestContext rc, Draft draft) {
    return draft.get(SalesInvoice.CUSTOMER_ID.name()) instanceof Long id
        ? customers.customer(uow, rc.companyId(), id)
        : Optional.empty();
  }

  private Map<Long, ProductInfo> products(UnitOfWork uow, RequestContext rc, Draft draft) {
    Set<Long> ids = new LinkedHashSet<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      if (draft.get(LINES, i, SalesInvoiceLine.PRODUCT_ID.name()) instanceof Long id) {
        ids.add(id);
      }
    }
    return ids.isEmpty() ? Map.of() : items.products(uow, rc.companyId(), ids);
  }
}
