package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Price;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.StaffRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindInvoiceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindOwnSalesStaffOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindSalesStaffOperation;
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
 * enabled customer, enabled tax categories; discounts, price overrides, their
 * reasons and the limits of whoever saves (SalesDiscountRules, §32.5, §32.7);
 * an enabled sales staff member wherever one is newly named (§33.11: a
 * disabled one stays where it was saved, and posting refuses it). A new
 * invoice created without one goes to the user's own sales staff record, if
 * they have one.
 *
 * <p>
 * A credit note (§28.7) is computed the same way, in positive amounts. One
 * that names the invoice it credits takes that invoice's customer, currency
 * and place of supply when left out, and is taxed at the invoice's date; the
 * invoice must be a posted one of the same customer, currency and place, and
 * crediting more than remains to credit is a warning (an error at posting).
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
  private final PricingApi pricing;
  private final TaxApi taxes;
  private final FindInvoiceOperation findInvoice;
  private final SalesDiscountRules discounts;
  private final FindSalesStaffOperation findStaff;
  private final FindOwnSalesStaffOperation findOwnStaff;

  public SalesInvoiceService(CustomersApi customers, ItemsApi items, PricingApi pricing, TaxApi taxes,
      CompanyApi company, FindInvoiceOperation findInvoice, FindSalesStaffOperation findStaff,
      FindOwnSalesStaffOperation findOwnStaff) {
    this.customers = customers;
    this.items = items;
    this.pricing = pricing;
    this.taxes = taxes;
    this.findInvoice = findInvoice;
    this.discounts = new SalesDiscountRules(pricing, company);
    this.findStaff = findStaff;
    this.findOwnStaff = findOwnStaff;
  }

  // ---- record rules ----

  /**
   * A new invoice is dated the work date: the session's, else the company's
   * today (§23.15 C13), and goes to the user's own sales staff record, if any
   * (§33.11).
   */
  @Override
  public Map<String, Object> defaults(UnitOfWork uow, RequestContext rc) {
    Map<String, Object> out = new HashMap<>();
    out.put(SalesInvoice.INVOICE_DATE.name(), rc.workDate());
    findOwnStaff.execute(uow, new FindOwnSalesStaffOperation.Input(rc.companyId(), rc.userId()))
        .ifPresent(id -> out.put(SalesInvoice.SALES_STAFF_ID.name(), id));
    return out;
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

  /** Posted or cancelled: no longer a draft. */
  static boolean posted(Map<String, Object> row) {
    return !InvoiceStatus.DRAFT.name().equals(String.valueOf(row.get(SalesInvoice.STATUS.name())));
  }

  static boolean isCreditNote(Draft draft) {
    return InvoiceKind.CREDIT_NOTE.name().equals(String.valueOf(draft.get(SalesInvoice.KIND.name())));
  }

  // ---- calculate ----

  @Override
  public void calculate(UnitOfWork uow, RequestContext rc, Draft draft) {
    Optional<PostingInvoice> credited = credited(uow, rc, draft);
    credited.ifPresent(inv -> {
      fillHeader(draft, SalesInvoice.CUSTOMER_ID.name(), inv.customerId());
      fillHeader(draft, SalesInvoice.CURRENCY_ID.name(), inv.currencyId());
      fillHeader(draft, SalesInvoice.PLACE_OF_SUPPLY.name(), inv.placeOfSupply());
    });
    Optional<CustomerInfo> customer = customer(uow, rc, draft);
    fillHeader(draft, customer);
    if (draft.id().isEmpty() && draft.get(SalesInvoice.SALES_STAFF_ID.name()) == null) {
      // a new invoice goes to whoever creates it, when they are sales staff (§33.11)
      findOwnStaff.execute(uow, new FindOwnSalesStaffOperation.Input(rc.companyId(), rc.userId()))
          .ifPresent(id -> draft.set(SalesInvoice.SALES_STAFF_ID.name(), id));
    }
    Map<Long, ProductInfo> products = products(uow, rc, draft);
    // a line's default price is the product's on the invoice's date (§32.3)
    LocalDate priceDate = draft.get(SalesInvoice.INVOICE_DATE.name()) instanceof LocalDate d ? d : rc.workDate();
    Map<Long, Price> prices = products.isEmpty() ? Map.of()
        : pricing.prices(uow, rc.companyId(), products.keySet(), priceDate);
    boolean creditNote = isCreditNote(draft);
    for (int i = 0; i < draft.size(LINES); i++) {
      draft.set(LINES, i, SalesInvoiceLine.LINE_NO.name(), (long) i + 1);
      fillLine(draft, i, products, prices, creditNote);
    }

    Optional<Currency> currency = draft.currency(SalesInvoice.TOTAL.name());
    if (currency.isEmpty()) {
      return; // no customer or currency yet: nothing to compute
    }
    Money subtotal = Money.zero(currency.get());
    // each line's quantity x price less its own discount, then the invoice's discount spread over them (§32.5)
    List<Money> afterLine = new ArrayList<>();
    Money lineDiscounts = subtotal;
    for (int i = 0; i < draft.size(LINES); i++) {
      Money gross = gross(draft, i);
      if (gross == null) {
        afterLine.add(null);
        continue;
      }
      Money off = SalesDiscounts.discount(gross, draft.decimal(LINES, i, SalesInvoiceLine.DISCOUNT_PERCENT.name()),
          draft.decimal(LINES, i, SalesInvoiceLine.DISCOUNT_AMOUNT.name()));
      lineDiscounts = lineDiscounts.plus(off);
      afterLine.add(gross.minus(off));
    }
    Money orderDiscount = SalesDiscounts.discount(SalesDiscounts.positiveTotal(subtotal, afterLine),
        draft.decimal(SalesInvoice.DISCOUNT_PERCENT.name()), draft.decimal(SalesInvoice.DISCOUNT_AMOUNT.name()));
    List<Money> shares = SalesDiscounts.spread(orderDiscount, afterLine);
    draft.set(SalesInvoice.LINE_DISCOUNT_TOTAL.name(), lineDiscounts);
    draft.set(SalesInvoice.ORDER_DISCOUNT_TOTAL.name(), orderDiscount);

    List<TaxLine> taxLines = new ArrayList<>();
    Map<String, Boolean> categories = new HashMap<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      if (afterLine.get(i) == null) {
        continue;
      }
      Money amount = afterLine.get(i).minus(shares.get(i));
      draft.set(LINES, i, SalesInvoiceLine.ORDER_DISCOUNT_AMOUNT.name(), shares.get(i));
      draft.set(LINES, i, SalesInvoiceLine.LINE_AMOUNT.name(), amount);
      draft.set(LINES, i, SalesInvoiceLine.TAX_AMOUNT.name(), Money.zero(currency.get()));
      subtotal = subtotal.plus(amount);
      if (draft.get(LINES, i, SalesInvoiceLine.TAX_CATEGORY_CODE.name()) instanceof String category
          && categories.computeIfAbsent(category, c -> taxes.isCategory(uow, rc.companyId(), c))) {
        taxLines.add(new TaxLine(String.valueOf(i), amount, category)); // an unknown one: validate says so
      }
    }

    Map<TaxKind, Money> byKind = new EnumMap<>(TaxKind.class);
    Money taxTotal = Money.zero(currency.get());
    // a credit note of an invoice is taxed as the invoice was: at its date
    LocalDate taxDate = credited.map(PostingInvoice::invoiceDate)
        .orElse(draft.get(SalesInvoice.INVOICE_DATE.name()) instanceof LocalDate d ? d : null);
    Optional<TaxResult> result = taxes(uow, rc.companyId(), draft, currency.get(), taxLines, taxDate);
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
    Money total = subtotal.plus(taxTotal);
    draft.set(SalesInvoice.TOTAL.name(), total);
    credited.filter(inv -> inv.currencyId() == currencyId(draft)).ifPresent(inv -> {
      BigDecimal remaining = inv.total().subtract(inv.creditedTotal());
      if (total.amount().compareTo(remaining) > 0) {
        draft.warn(SalesInvoice.TOTAL.name(), "CREDIT_EXCEEDS_INVOICE", "more than the " + remaining.toPlainString()
            + " that remains to credit on invoice " + inv.invoiceNo(),
            Map.of("invoiceNo", inv.invoiceNo(),
                "remaining", Money.of(remaining, currency.get())));
      }
    });
  }

  /** A line's quantity x unit price, rounded; null while either is missing. */
  static Money gross(Draft draft, int i) {
    BigDecimal quantity = draft.decimal(LINES, i, SalesInvoiceLine.QUANTITY.name());
    Money price = draft.money(LINES, i, SalesInvoiceLine.UNIT_PRICE.name());
    return quantity == null || price == null ? null : price.times(quantity).rounded();
  }

  private static long currencyId(Draft draft) {
    if (draft.get(SalesInvoice.CURRENCY_ID.name()) instanceof Long id) {
      return id;
    }
    return -1;
  }

  private static void fillHeader(Draft draft, String field, Object value) {
    if (draft.get(field) == null && value != null) {
      draft.set(field, value);
    }
  }

  /**
   * The customer's currency and place of supply, and the due date, where the
   * draft has none.
   */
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

  /**
   * A line's description, unit, tax category and price from its product, where
   * the line has none: the price on the invoice's date, else the product's
   * current one. That price is the line's list price (§32.5), when the product
   * is priced in the invoice's currency; a credit note has none (it gives back
   * what was charged).
   */
  private static void fillLine(Draft draft, int i, Map<Long, ProductInfo> products, Map<Long, Price> prices,
      boolean creditNote) {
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
      boolean sameCurrency = Long.valueOf(p.currencyId()).equals(draft.get(SalesInvoice.CURRENCY_ID.name()));
      Price dated = prices.get(p.id());
      BigDecimal listPrice = dated != null ? dated.unitPrice() : p.unitAmount();
      draft.set(LINES, i, SalesInvoiceLine.LIST_PRICE.name(), sameCurrency && !creditNote ? listPrice : null);
      if (draft.get(LINES, i, SalesInvoiceLine.UNIT_PRICE.name()) == null) {
        if (sameCurrency) {
          draft.set(LINES, i, SalesInvoiceLine.UNIT_PRICE.name(), listPrice);
        } else {
          draft.warn(at + SalesInvoiceLine.UNIT_PRICE.name(), "PRICE_IN_OTHER_CURRENCY", "product "
              + p.productNo() + " is priced in another currency: give the price",
              Map.of("productNo",
                  p.productNo()));
        }
      }
    }
    if (p == null) {
      draft.set(LINES, i, SalesInvoiceLine.LIST_PRICE.name(), null);
    }
    fill(draft, i, SalesInvoiceLine.TAX_CATEGORY_CODE.name(), p == null ? "STANDARD" : p.taxCategoryCode());
  }

  private static void fill(Draft draft, int i, String field, Object value) {
    if (draft.get(LINES, i, field) == null && value != null) {
      draft.set(LINES, i, field, value);
    }
  }

  /**
   * The taxes on {@code date}, or empty with a warning when they can't be
   * computed yet.
   */
  private Optional<TaxResult> taxes(UnitOfWork uow, long companyId, Draft draft, Currency currency,
      List<TaxLine> lines, LocalDate date) {
    String place = (String) draft.get(SalesInvoice.PLACE_OF_SUPPLY.name());
    if (date == null || lines.isEmpty()) {
      return Optional.empty();
    }
    if (place == null) {
      draft.warn(SalesInvoice.PLACE_OF_SUPPLY.name(), "PLACE_OF_SUPPLY_REQUIRED",
          "the place of supply is needed to calculate the taxes", Map.of());
      return Optional.empty();
    }
    try {
      return Optional.of(taxes.calculate(uow, companyId, new TaxRequest(date, place, currency, lines)));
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
    if (!isCreditNote(draft) && draft.get(SalesInvoice.CREDITED_INVOICE_ID.name()) != null) {
      v.add(SalesInvoice.CREDITED_INVOICE_ID.name(), "NOT_A_CREDIT_NOTE", "only a credit note credits an invoice");
    }
    credited(uow, rc, draft).ifPresent(inv -> checkCredited(draft, inv, v));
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
          && !categories.computeIfAbsent(code, c -> taxes.isCategory(uow, rc.companyId(), c))) {
        v.add(LINES + "[" + i + "]." + SalesInvoiceLine.TAX_CATEGORY_CODE.name(), "UNKNOWN_TAX_CATEGORY",
            "no enabled tax category " + code, Validation.params("code", code));
      }
    }
    discounts.validate(uow, rc, draft, v, products(uow, rc, draft), isCreditNote(draft));
    checkSalesStaff(uow, rc, draft, v);
  }

  /**
   * A sales staff member newly named, on the header or a line, must be enabled
   * (SALES_STAFF_DISABLED); one already saved there may stay. An unknown one
   * is the generic INVALID_REFERENCE.
   */
  private void checkSalesStaff(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    String field = SalesInvoice.SALES_STAFF_ID.name();
    Map<String, Long> named = new LinkedHashMap<>();
    if (draft.get(field) instanceof Long id && !id.equals(draft.stored(field))) {
      named.put(field, id);
    }
    String lineField = SalesInvoiceLine.SALES_STAFF_ID.name();
    for (int i = 0; i < draft.size(LINES); i++) {
      if (draft.get(LINES, i, lineField) instanceof Long id && !id.equals(draft.stored(LINES, i, lineField))) {
        named.put(LINES + "[" + i + "]." + lineField, id);
      }
    }
    if (named.isEmpty()) {
      return;
    }
    Map<Long, StaffRow> staff = findStaff.execute(uow, new FindSalesStaffOperation.Input(rc.companyId(),
        new LinkedHashSet<>(named.values())));
    named.forEach((at, id) -> {
      StaffRow s = staff.get(id);
      if (s != null && !s.enabled()) {
        v.add(at, "SALES_STAFF_DISABLED", "sales staff " + s.code() + " is disabled",
            Validation.params("code", s.code()));
      }
    });
  }

  /** What makes a credited invoice wrong for this draft. */
  private static void checkCredited(Draft draft, PostingInvoice inv, Validation v) {
    String no = inv.invoiceNo() == null ? String.valueOf(inv.id()) : inv.invoiceNo();
    if (inv.kind() != InvoiceKind.INVOICE || inv.status() != InvoiceStatus.POSTED) {
      v.add(SalesInvoice.CREDITED_INVOICE_ID.name(), "INVOICE_NOT_CREDITABLE", "only a posted invoice not credited"
          + " in full can be credited", Validation.params("invoiceNo", no));
      return;
    }
    if (!Long.valueOf(inv.customerId()).equals(draft.get(SalesInvoice.CUSTOMER_ID.name()))) {
      v.add(SalesInvoice.CUSTOMER_ID.name(), "CREDIT_CUSTOMER_MISMATCH", "invoice " + no + " is another customer's",
          Validation.params("invoiceNo", no));
    }
    if (!Long.valueOf(inv.currencyId()).equals(draft.get(SalesInvoice.CURRENCY_ID.name()))) {
      v.add(SalesInvoice.CURRENCY_ID.name(), "CREDIT_CURRENCY_MISMATCH", "invoice " + no
          + " is in another currency", Validation.params("invoiceNo", no));
    }
    if (inv.placeOfSupply() != null && !inv.placeOfSupply().equals(draft.get(SalesInvoice.PLACE_OF_SUPPLY.name()))) {
      v.add(SalesInvoice.PLACE_OF_SUPPLY.name(), "CREDIT_PLACE_MISMATCH", "invoice " + no + " was supplied in "
          + inv.placeOfSupply(), Validation.params("invoiceNo", no, "placeOfSupply", inv.placeOfSupply()));
    }
  }

  // ---- lookups ----

  /** The invoice a credit note credits, when it names one that exists. */
  private Optional<PostingInvoice> credited(UnitOfWork uow, RequestContext rc, Draft draft) {
    return isCreditNote(draft) && draft.get(SalesInvoice.CREDITED_INVOICE_ID.name()) instanceof Long id
        ? findInvoice.execute(uow, new FindInvoiceOperation.Input(rc.companyId(), id, false))
        : Optional.empty();
  }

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
