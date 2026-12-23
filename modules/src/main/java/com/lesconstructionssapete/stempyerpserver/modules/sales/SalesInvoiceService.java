package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.LocationInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductUnits;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.UnitInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Price;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.CreditedLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindDefaultLocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindDefaultPaymentDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindInvoiceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCreditOriginalsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCreditedLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi.Employee;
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
import com.lesconstructionssapete.stempyerpserver.shared.Discounts;
import com.lesconstructionssapete.stempyerpserver.shared.Money;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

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
 * invoice created without one goes to the user's own employee record, if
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
 * Stock (§30.8): a new invoice leaves from the sales setup's default
 * location, a credit note comes back to its invoice's. A credit note line
 * naming the invoice line it credits (creditedLineId) takes that line's
 * product, description, unit, tax category and net unit price when left out.
 * An inventory line's quantity must be above zero (stock comes back through a
 * credit note); a location newly named must be enabled, and sellable on an
 * invoice. No location while lines move stock, and a return of more than
 * remains on the invoice line, are warnings (errors at posting).
 *
 * <p>
 * A field is only filled when the draft has no value for it: leave it out of
 * the request to get the default (sending it as null is READ_ONLY, since the
 * server sets it).
 */
public class SalesInvoiceService implements DocumentRules {

  static final String LINES = SalesInvoice.LINES_REL.name();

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
  private final StaffApi staff;
  private final InventoryApi inventory;
  private final FindDefaultLocationOperation findDefaultLocation;
  private final FindDefaultPaymentDaysOperation findDefaultPaymentDays;
  private final LoadCreditedLinesOperation loadCreditedLines;
  private final LoadCreditOriginalsOperation loadOriginals;
  /** The header's date field: the invoice date, or a sales order's date (SalesOrderService). */
  private final String dateField;
  /** False for a sales order: no due date, no credit note. */
  private final boolean invoice;

  public SalesInvoiceService(CustomersApi customers, ItemsApi items, PricingApi pricing, TaxApi taxes,
      CompanyApi company, FindInvoiceOperation findInvoice, StaffApi staff, InventoryApi inventory,
      FindDefaultLocationOperation findDefaultLocation, FindDefaultPaymentDaysOperation findDefaultPaymentDays,
      LoadCreditedLinesOperation loadCreditedLines, LoadCreditOriginalsOperation loadOriginals) {
    this(customers, items, pricing, taxes, company, findInvoice, staff, inventory, findDefaultLocation,
        findDefaultPaymentDays, loadCreditedLines, loadOriginals, SalesInvoice.INVOICE_DATE.name(), true);
  }

  /**
   * For a document priced as an invoice is (a sales order, §33.8): its header
   * and lines name their fields as an invoice's, but its date
   * {@code dateField}; without {@code invoice}, no due date.
   */
  protected SalesInvoiceService(CustomersApi customers, ItemsApi items, PricingApi pricing, TaxApi taxes,
      CompanyApi company, FindInvoiceOperation findInvoice, StaffApi staff, InventoryApi inventory,
      FindDefaultLocationOperation findDefaultLocation, FindDefaultPaymentDaysOperation findDefaultPaymentDays,
      LoadCreditedLinesOperation loadCreditedLines, LoadCreditOriginalsOperation loadOriginals, String dateField,
      boolean invoice) {
    this.dateField = dateField;
    this.invoice = invoice;
    this.customers = customers;
    this.items = items;
    this.pricing = pricing;
    this.taxes = taxes;
    this.findInvoice = findInvoice;
    this.discounts = new SalesDiscountRules(pricing, company);
    this.staff = staff;
    this.inventory = inventory;
    this.findDefaultLocation = findDefaultLocation;
    this.findDefaultPaymentDays = findDefaultPaymentDays;
    this.loadCreditedLines = loadCreditedLines;
    this.loadOriginals = loadOriginals;
  }

  // ---- record rules ----

  /**
   * A new invoice is dated the work date: the session's, else the company's
   * today (§23.15 C13), goes to the user's own employee record, if any
   * (§33.11), and leaves from the sales setup's default location (§30.8).
   */
  @Override
  public Map<String, Object> defaults(UnitOfWork uow, RequestContext rc) {
    Map<String, Object> out = new HashMap<>();
    out.put(dateField, rc.workDate());
    findDefaultLocation.execute(uow, rc.companyId())
        .ifPresent(id -> out.put(SalesInvoice.LOCATION_ID.name(), id));
    staff.ownEmployee(uow, rc.companyId(), rc.userId())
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
      fillHeader(draft, SalesInvoice.LOCATION_ID.name(), inv.locationId());
      // taxed as the invoice was: with its exemption, whatever the request says (§19.7)
      draft.set(SalesInvoice.TAX_EXEMPTION_CODE.name(), inv.taxExemptionCode());
      draft.set(SalesInvoice.TAX_EXEMPTION_NUMBER.name(), inv.taxExemptionNumber());
      draft.set(SalesInvoice.TAX_EXEMPTION_HOLDER.name(), inv.taxExemptionHolder());
    });
    if (draft.id().isEmpty() && credited.isEmpty() && draft.get(SalesInvoice.LOCATION_ID.name()) == null) {
      // a new document leaves from the setup's default location (§30.8)
      findDefaultLocation.execute(uow, rc.companyId())
          .ifPresent(id -> draft.set(SalesInvoice.LOCATION_ID.name(), id));
    }
    Map<Long, CreditedLine> creditedLines = creditedLines(uow, rc, draft, credited);
    fillCreditKinds(draft);
    fillCreditedLines(draft, creditedLines);
    Optional<CustomerInfo> customer = customer(uow, rc, draft);
    fillHeader(draft, customer);
    fillDueDate(uow, rc, draft, customer);
    if (credited.isEmpty()) {
      fillTaxExemption(uow, rc, draft, customer);
    }
    if (draft.id().isEmpty() && draft.get(SalesInvoice.SALES_STAFF_ID.name()) == null) {
      // a new invoice goes to whoever creates it, when they are sales staff (§33.11)
      staff.ownEmployee(uow, rc.companyId(), rc.userId())
          .ifPresent(id -> draft.set(SalesInvoice.SALES_STAFF_ID.name(), id));
    }
    Map<Long, ProductInfo> products = products(uow, rc, draft);
    // a line's default price is the product's on the invoice's date (§32.3)
    LocalDate priceDate = draft.get(dateField) instanceof LocalDate d ? d : rc.workDate();
    Map<Long, Price> prices = products.isEmpty() ? Map.of()
        : pricing.prices(uow, rc.companyId(), products.keySet(), priceDate);
    Map<Long, ProductUnits> units = products.isEmpty() ? Map.of()
        : items.units(uow, rc.companyId(), products.keySet());
    boolean creditNote = isCreditNote(draft);
    for (int i = 0; i < draft.size(LINES); i++) {
      draft.set(LINES, i, SalesInvoiceLine.LINE_NO.name(), (long) i + 1);
      fillLine(draft, i, products, units, prices, creditNote);
    }
    stockWarnings(draft, products, creditNote);

    Optional<Currency> currency = draft.currency(SalesInvoice.TOTAL.name());
    if (currency.isEmpty()) {
      return; // no customer or currency yet: nothing to compute
    }
    Money subtotal = Money.zero(currency.get());
    // credited lines are priced from the lines they credit (§28.7): only with the
    // invoice in the draft's currency
    Map<Integer, CreditPricing.Credit> credits = credits(draft,
        credited.filter(inv -> inv.currencyId() == currencyId(draft)).isPresent() ? creditedLines : Map.of());
    // each line's quantity x price less its own discount, then the invoice's
    // discount spread over them (§32.5);
    // a RETURN is credited as it was sold: no discount of its own, no share of the
    // credit note's
    List<Money> afterLine = new ArrayList<>();
    Money lineDiscounts = subtotal;
    for (int i = 0; i < draft.size(LINES); i++) {
      Money gross = credits.get(i) instanceof CreditPricing.Credit c && c.kind() == CreditKind.RETURN ? null
          : gross(draft, i);
      if (gross == null) {
        afterLine.add(null);
        continue;
      }
      Money off = Discounts.discount(gross, draft.decimal(LINES, i, SalesInvoiceLine.DISCOUNT_PERCENT.name()),
          draft.decimal(LINES, i, SalesInvoiceLine.DISCOUNT_AMOUNT.name()));
      lineDiscounts = lineDiscounts.plus(off);
      afterLine.add(gross.minus(off));
    }
    Money orderDiscount = Discounts.discount(Discounts.positiveTotal(subtotal, afterLine),
        draft.decimal(SalesInvoice.DISCOUNT_PERCENT.name()), draft.decimal(SalesInvoice.DISCOUNT_AMOUNT.name()));
    List<Money> shares = Discounts.spread(orderDiscount, afterLine);
    draft.set(SalesInvoice.LINE_DISCOUNT_TOTAL.name(), lineDiscounts);
    draft.set(SalesInvoice.ORDER_DISCOUNT_TOTAL.name(), orderDiscount);

    SortedMap<Integer, CreditPricing.Priced> priced = priceCredits(uow, rc, draft, credited, creditedLines, credits,
        afterLine, shares, currency.get());
    List<TaxLine> taxLines = new ArrayList<>();
    Map<String, Boolean> categories = new HashMap<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      Money amount;
      if (priced.get(i) instanceof CreditPricing.Priced p && credits.get(i).kind() == CreditKind.RETURN) {
        amount = Money.of(p.amount(), currency.get());
        draft.set(LINES, i, SalesInvoiceLine.ORDER_DISCOUNT_AMOUNT.name(), Money.zero(currency.get()));
      } else if (afterLine.get(i) != null) {
        amount = afterLine.get(i).minus(shares.get(i));
        draft.set(LINES, i, SalesInvoiceLine.ORDER_DISCOUNT_AMOUNT.name(), shares.get(i));
      } else {
        continue;
      }
      draft.set(LINES, i, SalesInvoiceLine.LINE_AMOUNT.name(), amount);
      draft.set(LINES, i, SalesInvoiceLine.TAX_AMOUNT.name(), Money.zero(currency.get()));
      subtotal = subtotal.plus(amount);
      if (!priced.containsKey(i)
          && draft.get(LINES, i, SalesInvoiceLine.TAX_CATEGORY_CODE.name()) instanceof String category
          && categories.computeIfAbsent(category, c -> taxes.isCategory(uow, rc.companyId(), c))) {
        taxLines.add(new TaxLine(String.valueOf(i), amount, category)); // an unknown one: validate says so
      }
    }

    Map<TaxKind, Money> byKind = new EnumMap<>(TaxKind.class);
    Money taxTotal = Money.zero(currency.get());
    // a credit note of an invoice is taxed as the invoice was: at its date
    LocalDate taxDate = credited.map(PostingInvoice::invoiceDate)
        .orElse(draft.get(dateField) instanceof LocalDate d ? d : null);
    Optional<TaxResult> computed = taxes(uow, rc.companyId(), draft, currency.get(), taxLines, taxDate);
    // a credited line keeps the taxes of the line it credits (§19's snapshot), pro
    // rata
    Optional<TaxResult> result = priced.isEmpty() ? computed
        : Optional.of(Credits.combine(currency.get(), computed.orElse(null), priced));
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

  /**
   * A credit note line naming the invoice line it credits takes that line's
   * product, description, unit, tax category and net unit price (its amount
   * over its quantity, after every discount) when left out, and always its
   * conversion: it credits units as they were sold.
   */
  private static void fillCreditedLines(Draft draft, Map<Long, CreditedLine> credited) {
    for (int i = 0; i < draft.size(LINES); i++) {
      if (!(draft.get(LINES, i, SalesInvoiceLine.CREDITED_LINE_ID.name()) instanceof Long id)
          || !credited.containsKey(id)) {
        continue;
      }
      CreditedLine c = credited.get(id);
      fill(draft, i, SalesInvoiceLine.PRODUCT_ID.name(), c.productId());
      fill(draft, i, SalesInvoiceLine.DESCRIPTION.name(), c.description());
      fill(draft, i, SalesInvoiceLine.UNIT_OF_MEASURE_ID.name(), c.unitOfMeasureId());
      // credited in the unit it was sold in, at the conversion it was sold at (§33.17)
      UnitConversion sold = UnitConversion.of(c.unitQuantity(), c.stockQuantity());
      draft.set(LINES, i, SalesInvoiceLine.UNIT_QUANTITY.name(), sold.unitQuantity());
      draft.set(LINES, i, SalesInvoiceLine.STOCK_QUANTITY.name(), sold.stockQuantity());
      fill(draft, i, SalesInvoiceLine.TAX_CATEGORY_CODE.name(), c.taxCategoryCode());
      if (!isPriceCredit(draft, i) && c.quantity().signum() != 0) {
        // a RETURN's price is set again by priceCredits, from what remains of the line
        fill(draft, i, SalesInvoiceLine.UNIT_PRICE.name(),
            c.lineAmount().divide(c.quantity(), 4, RoundingMode.HALF_UP));
      }
    }
  }

  /**
   * A line naming the invoice line it credits credits units of it (RETURN)
   * unless it says PRICE; a PRICE credit brings no stock back.
   */
  private static void fillCreditKinds(Draft draft) {
    for (int i = 0; i < draft.size(LINES); i++) {
      if (!(draft.get(LINES, i, SalesInvoiceLine.CREDITED_LINE_ID.name()) instanceof Long)) {
        continue;
      }
      if (draft.get(LINES, i, SalesInvoiceLine.CREDIT_KIND.name()) == null) {
        draft.set(LINES, i, SalesInvoiceLine.CREDIT_KIND.name(), CreditKind.RETURN);
      }
      if (isPriceCredit(draft, i)) {
        draft.set(LINES, i, SalesInvoiceLine.RETURN_TO_STOCK.name(), Boolean.FALSE);
      }
    }
  }

  static boolean isPriceCredit(Draft draft, int i) {
    return CreditKind.PRICE.name().equals(String.valueOf(draft.get(LINES, i, SalesInvoiceLine.CREDIT_KIND.name())));
  }

  /**
   * The credited lines of a draft by index, of lines of {@code creditedLines}:
   * RETURN with its units, PRICE.
   */
  private static Map<Integer, CreditPricing.Credit> credits(Draft draft, Map<Long, CreditedLine> creditedLines) {
    Map<Integer, CreditPricing.Credit> out = new HashMap<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      if (draft.get(LINES, i, SalesInvoiceLine.CREDITED_LINE_ID.name()) instanceof Long id
          && creditedLines.containsKey(id)) {
        BigDecimal quantity = draft.decimal(LINES, i, SalesInvoiceLine.QUANTITY.name());
        boolean price = isPriceCredit(draft, i);
        if (quantity != null || price) {
          out.put(i, new CreditPricing.Credit(id, price ? CreditKind.PRICE : CreditKind.RETURN, quantity, null));
        }
      }
    }
    return out;
  }

  /**
   * The credited lines priced (CreditPricing): a RETURN's unit price and
   * amount set from what remains of its line, a PRICE credit at its amount
   * after discounts; more than remains is a warning (CREDIT_EXCEEDS_SOLD on
   * the quantity, CREDIT_EXCEEDS_LINE on the unit price; errors at posting).
   * A PRICE credit without its amount yet is left out.
   */
  private SortedMap<Integer, CreditPricing.Priced> priceCredits(UnitOfWork uow, RequestContext rc, Draft draft,
      Optional<PostingInvoice> credited, Map<Long, CreditedLine> creditedLines,
      Map<Integer, CreditPricing.Credit> credits, List<Money> afterLine,
      List<Money> shares, Currency currency) {
    SortedMap<Integer, CreditPricing.Priced> out = new TreeMap<>();
    if (credits.isEmpty()) {
      return out;
    }
    List<Integer> order = new ArrayList<>();
    List<CreditPricing.Credit> asks = new ArrayList<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      CreditPricing.Credit c = credits.get(i);
      if (c == null) {
        continue;
      }
      if (c.kind() == CreditKind.PRICE) {
        if (afterLine.get(i) == null) {
          continue;
        }
        c = new CreditPricing.Credit(c.lineId(), c.kind(), c.quantity(), afterLine.get(i).minus(shares.get(i))
            .amount());
      }
      order.add(i);
      asks.add(c);
    }
    List<CreditPricing.Priced> priced = CreditPricing.price(loadOriginals.execute(uow,
        new LoadCreditOriginalsOperation.Input(rc.companyId(), credited.orElseThrow().id())), asks,
        currency.getDefaultFractionDigits());
    for (int k = 0; k < order.size(); k++) {
      int i = order.get(k);
      CreditPricing.Priced p = priced.get(k);
      out.put(i, p);
      if (asks.get(k).kind() == CreditKind.RETURN && p.unitPrice() != null) {
        draft.set(LINES, i, SalesInvoiceLine.UNIT_PRICE.name(), p.unitPrice());
      }
      warnCredit(draft, i, p, creditedLines.get(asks.get(k).lineId()).lineNo(), currency);
    }
    return out;
  }

  private static void warnCredit(Draft draft, int i, CreditPricing.Priced p, long lineNo, Currency currency) {
    if (p.problem() == null) {
      return;
    }
    if (p.problem() == CreditPricing.Problem.EXCEEDS_SOLD) {
      draft.warn(LINES + "[" + i + "]." + SalesInvoiceLine.QUANTITY.name(), "CREDIT_EXCEEDS_SOLD", "only "
          + p.remainingUnits().stripTrailingZeros().toPlainString() + " remain to credit on the line",
          Map.of("remaining", p.remainingUnits(), "lineNo", lineNo));
    } else {
      draft.warn(LINES + "[" + i + "]." + SalesInvoiceLine.UNIT_PRICE.name(), "CREDIT_EXCEEDS_LINE", "only "
          + p.remainingAmount().toPlainString() + " remain to credit on the line",
          Map.of("remaining", Money.of(p.remainingAmount(), currency), "lineNo", lineNo));
    }
  }

  /**
   * What posting would refuse about the stock, as a warning while editing: no
   * location while lines move stock (§30.8). A return of more than remains
   * on its line is CREDIT_EXCEEDS_SOLD (priceCredits): only RETURN credits
   * bring stock back.
   */
  private static void stockWarnings(Draft draft, Map<Long, ProductInfo> products, boolean creditNote) {
    boolean moves = false;
    for (int i = 0; i < draft.size(LINES) && !moves; i++) {
      ProductInfo p = draft.get(LINES, i, SalesInvoiceLine.PRODUCT_ID.name()) instanceof Long id
          ? products.get(id)
          : null;
      moves = SalesStockService.movesStock(p, creditNote, returnToStock(draft, i),
          draft.decimal(LINES, i, SalesInvoiceLine.QUANTITY.name()));
    }
    if (moves && draft.get(SalesInvoice.LOCATION_ID.name()) == null) {
      draft.warn(SalesInvoice.LOCATION_ID.name(), "LOCATION_REQUIRED", "the location the stock "
          + (creditNote ? "comes back to" : "leaves from") + " is needed to post", Map.of());
    }
  }

  /**
   * A line's returnToStock: true unless it says false (an invoice's lines always
   * move their stock).
   */
  private static boolean returnToStock(Draft draft, int i) {
    return !Boolean.FALSE.equals(draft.get(LINES, i, SalesInvoiceLine.RETURN_TO_STOCK.name()));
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
   * The customer's currency and place of supply, where the draft has none.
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
  }

  /**
   * The due date where the draft has none: the invoice date plus the
   * customer's payment days, else the sales setup's, else 30 (§33.15 step 7).
   */
  private void fillDueDate(UnitOfWork uow, RequestContext rc, Draft draft, Optional<CustomerInfo> customer) {
    if (!invoice || draft.get(SalesInvoice.DUE_DATE.name()) != null
        || !(draft.get(SalesInvoice.INVOICE_DATE.name()) instanceof LocalDate date)) {
      return;
    }
    Long days = customer.map(CustomerInfo::paymentDays).orElse(null);
    if (days == null) {
      days = findDefaultPaymentDays.execute(uow, rc.companyId()).orElse((long) SalesSetup.DEFAULT_DAYS);
    }
    draft.set(SalesInvoice.DUE_DATE.name(), date.plusDays(days));
  }

  /**
   * The customer's tax exemption on file (§19.7), when it holds on the
   * invoice date and its type is enabled: on a new draft that names none,
   * and on a draft changing customer that leaves its exemption as it was
   * (the new customer's replaces it, or none). An exemption the request
   * gives, or one removed by hand, stays.
   */
  private void fillTaxExemption(UnitOfWork uow, RequestContext rc, Draft draft, Optional<CustomerInfo> customer) {
    String code = SalesInvoice.TAX_EXEMPTION_CODE.name();
    String number = SalesInvoice.TAX_EXEMPTION_NUMBER.name();
    String holder = SalesInvoice.TAX_EXEMPTION_HOLDER.name();
    boolean fill;
    if (draft.id().isEmpty()) {
      fill = draft.get(code) == null;
    } else {
      Object stored = draft.stored(SalesInvoice.CUSTOMER_ID.name());
      fill = stored != null && !stored.equals(draft.get(SalesInvoice.CUSTOMER_ID.name()))
          && Objects.equals(draft.get(code), draft.stored(code))
          && Objects.equals(draft.get(number), draft.stored(number));
    }
    if (!fill) {
      return;
    }
    LocalDate date = draft.get(dateField) instanceof LocalDate d ? d : rc.workDate();
    Optional<CustomersApi.TaxExemptionOnFile> onFile = customer.flatMap(c -> c.taxExemptionOn(date))
        .filter(e -> taxes.exemption(uow, rc.companyId(), e.code()).filter(TaxApi.Exemption::enabled).isPresent());
    if (onFile.isEmpty() && draft.id().isEmpty()) {
      return;
    }
    draft.set(code, onFile.map(CustomersApi.TaxExemptionOnFile::code).orElse(null));
    draft.set(number, onFile.map(CustomersApi.TaxExemptionOnFile::number).orElse(null));
    draft.set(holder, (Object) null);
  }

  /**
   * A line's description, unit, tax category and price from its product, where
   * the line has none: the unit the product sells in (its sales unit; a line
   * changing product takes the new one's unless it names a unit), with that
   * unit's conversion to the stock unit, kept while the line keeps its
   * product and unit (§33.17); the price on the invoice's date, else the
   * product's current one, per the price unit, in the line's unit to the
   * cent (ProductUnits.priceIn). That price is the line's list price (§32.5),
   * when the product is priced in the invoice's currency; a credit note has
   * none (it gives back what was charged). A line changing unit takes the new
   * unit's price, its override reason dropped, unless the request gives the
   * price too. A line crediting an invoice line keeps that line's unit and
   * conversion (fillCreditedLines).
   */
  private static void fillLine(Draft draft, int i, Map<Long, ProductInfo> products, Map<Long, ProductUnits> units,
      Map<Long, Price> prices, boolean creditNote) {
    String at = LINES + "[" + i + "].";
    ProductInfo p = draft.get(LINES, i, SalesInvoiceLine.PRODUCT_ID.name()) instanceof Long id ? products.get(id)
        : null;
    if (p != null) {
      fill(draft, i, SalesInvoiceLine.DESCRIPTION.name(), p.name());
      ProductUnits u = units.get(p.id());
      boolean crediting = draft.get(LINES, i, SalesInvoiceLine.CREDITED_LINE_ID.name()) instanceof Long;
      UnitConversion conversion = crediting ? UnitConversion.of(
          draft.decimal(LINES, i, SalesInvoiceLine.UNIT_QUANTITY.name()),
          draft.decimal(LINES, i, SalesInvoiceLine.STOCK_QUANTITY.name())) : fillUnit(draft, i, p, u);
      if (!p.isEnabled()) {
        draft.warn(at + SalesInvoiceLine.PRODUCT_ID.name(), "PRODUCT_DISABLED", "product " + p.productNo()
            + " is disabled", Map.of("productNo", p.productNo()));
      }
      boolean sameCurrency = Long.valueOf(p.currencyId()).equals(draft.get(SalesInvoice.CURRENCY_ID.name()));
      Price dated = prices.get(p.id());
      BigDecimal perPriceUnit = dated != null ? dated.unitPrice() : p.unitAmount();
      BigDecimal listPrice = perPriceUnit == null || conversion == null ? null
          : conversion.priceFrom(perPriceUnit, u == null ? UnitConversion.ONE : u.price().conversion());
      draft.set(LINES, i, SalesInvoiceLine.LIST_PRICE.name(), sameCurrency && !creditNote ? listPrice : null);
      BigDecimal given = draft.decimal(LINES, i, SalesInvoiceLine.UNIT_PRICE.name());
      boolean repriced = !crediting && sameCurrency && listPrice != null && given != null
          && unitChanged(draft, i) && !changed(given, draft.stored(LINES, i, SalesInvoiceLine.UNIT_PRICE.name()));
      if (repriced) {
        draft.set(LINES, i, SalesInvoiceLine.UNIT_PRICE.name(), listPrice);
        draft.set(LINES, i, SalesInvoiceLine.PRICE_OVERRIDE_REASON_CODE.name(), (Object) null);
      } else if (given == null) {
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

  /**
   * A product line's unit (the one it names, else the sales unit; a line
   * changing product without naming a unit: the new product's sales unit) and
   * its conversion: the line's own while its product and unit stay, else the
   * product's for that unit; null for a unit the product isn't counted in
   * (validate: NOT_A_PRODUCT_UNIT).
   */
  private static UnitConversion fillUnit(Draft draft, int i, ProductInfo p, ProductUnits u) {
    String unitField = SalesInvoiceLine.UNIT_OF_MEASURE_ID.name();
    boolean productChanged = productChanged(draft, i);
    Object named = draft.get(LINES, i, unitField);
    if (!(named instanceof Long) || productChanged && named.equals(draft.stored(LINES, i, unitField))) {
      draft.set(LINES, i, unitField, p.salesUnitId());
    }
    long unitId = (Long) draft.get(LINES, i, unitField);
    UnitConversion conversion;
    if (!productChanged && !unitChanged(draft, i)
        && draft.stored(LINES, i, SalesInvoiceLine.UNIT_QUANTITY.name()) != null) {
      conversion = UnitConversion.of((BigDecimal) draft.stored(LINES, i, SalesInvoiceLine.UNIT_QUANTITY.name()),
          (BigDecimal) draft.stored(LINES, i, SalesInvoiceLine.STOCK_QUANTITY.name()));
    } else if (u == null) {
      conversion = unitId == p.unitOfMeasureId() ? UnitConversion.ONE : null;
    } else {
      conversion = u.unit(unitId).map(UnitInfo::conversion).orElse(null);
    }
    if (conversion != null) {
      draft.set(LINES, i, SalesInvoiceLine.UNIT_QUANTITY.name(), conversion.unitQuantity());
      draft.set(LINES, i, SalesInvoiceLine.STOCK_QUANTITY.name(), conversion.stockQuantity());
    }
    return conversion;
  }

  /** A line saved in another unit than the one it now names. */
  private static boolean unitChanged(Draft draft, int i) {
    Object stored = draft.stored(LINES, i, SalesInvoiceLine.UNIT_OF_MEASURE_ID.name());
    return stored != null && !stored.equals(draft.get(LINES, i, SalesInvoiceLine.UNIT_OF_MEASURE_ID.name()));
  }

  /** A line saved with another product than the one it now names. */
  private static boolean productChanged(Draft draft, int i) {
    Object stored = draft.stored(LINES, i, SalesInvoiceLine.PRODUCT_ID.name());
    return stored != null && !stored.equals(draft.get(LINES, i, SalesInvoiceLine.PRODUCT_ID.name()));
  }

  /** A unit price the request set: none was stored, or another one. */
  private static boolean changed(BigDecimal given, Object stored) {
    return !(stored instanceof BigDecimal s) || s.compareTo(given) != 0;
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
      Set<TaxKind> exempt = draft.get(SalesInvoice.TAX_EXEMPTION_CODE.name()) instanceof String code
          ? taxes.exemption(uow, companyId, code).map(TaxApi.Exemption::kinds).orElse(Set.of())
          : Set.of();
      return Optional.of(taxes.calculate(uow, companyId, new TaxRequest(date, place, currency, lines, exempt)));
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
    Optional<PostingInvoice> credited = credited(uow, rc, draft);
    credited.ifPresent(inv -> checkCredited(draft, inv, v));
    if (credited.isEmpty() && isCreditNote(draft)
        && draft.get(SalesInvoice.CREDITED_INVOICE_ID.name()) instanceof Long id) {
      // a draft, or no invoice at all: only posted ones are credited (§28.12)
      v.add(SalesInvoice.CREDITED_INVOICE_ID.name(), "INVOICE_NOT_CREDITABLE", "only a posted invoice not credited"
          + " in full can be credited", Validation.params("invoiceNo", String.valueOf(id)));
    }
    if (draft.size(LINES) == 0) {
      v.add(LINES, "NO_LINES", "the document needs at least one line");
    }
    if (draft.get(SalesInvoice.INVOICE_DATE.name()) instanceof LocalDate invoiceDate
        && draft.get(SalesInvoice.DUE_DATE.name()) instanceof LocalDate dueDate && dueDate.isBefore(invoiceDate)) {
      v.add(SalesInvoice.DUE_DATE.name(), "DUE_BEFORE_INVOICE", "the due date is before the invoice date");
    }
    customer(uow, rc, draft).filter(c -> !c.isEnabled()).ifPresent(c -> v.add(SalesInvoice.CUSTOMER_ID.name(),
        "CUSTOMER_DISABLED", "customer " + c.customerNo() + " is disabled",
        Validation.params("customerNo", c.customerNo())));
    checkTaxExemption(uow, rc, draft, v);
    Map<String, Boolean> categories = new HashMap<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      if (draft.get(LINES, i, SalesInvoiceLine.TAX_CATEGORY_CODE.name()) instanceof String code
          && !categories.computeIfAbsent(code, c -> taxes.isCategory(uow, rc.companyId(), c))) {
        v.add(LINES + "[" + i + "]." + SalesInvoiceLine.TAX_CATEGORY_CODE.name(), "UNKNOWN_TAX_CATEGORY",
            "no enabled tax category " + code, Validation.params("code", code));
      }
    }
    Map<Long, ProductInfo> products = products(uow, rc, draft);
    discounts.validate(uow, rc, draft, v, products, isCreditNote(draft));
    checkSalesStaff(uow, rc, draft, v);
    checkStock(uow, rc, draft, v, products);
    checkUnits(uow, rc, draft, v, products);
  }

  /**
   * A product line's unit newly chosen (or kept through a change of
   * product): one of the product's (NOT_A_PRODUCT_UNIT), sellable
   * (NOT_SELLABLE), enabled (UNIT_DISABLED); a line already saved in it may
   * stay. A line crediting an invoice line stays in its unit (UNIT_AS_SOLD).
   * A quantity newly given, or in a unit newly chosen, has no more decimals
   * than the unit allows (TOO_MANY_DECIMALS).
   */
  private void checkUnits(UnitOfWork uow, RequestContext rc, Draft draft, Validation v,
      Map<Long, ProductInfo> products) {
    Map<Long, ProductUnits> units = products.isEmpty() ? Map.of()
        : items.units(uow, rc.companyId(), products.keySet());
    Map<Long, CreditedLine> creditedLines = creditedLines(uow, rc, draft, credited(uow, rc, draft));
    String unitField = SalesInvoiceLine.UNIT_OF_MEASURE_ID.name();
    String quantityField = SalesInvoiceLine.QUANTITY.name();
    for (int i = 0; i < draft.size(LINES); i++) {
      ProductInfo p = draft.get(LINES, i, SalesInvoiceLine.PRODUCT_ID.name()) instanceof Long id
          ? products.get(id)
          : null;
      ProductUnits u = p == null ? null : units.get(p.id());
      if (u == null || !(draft.get(LINES, i, unitField) instanceof Long unitId)) {
        continue;
      }
      String at = LINES + "[" + i + "].";
      boolean newUnit = unitChanged(draft, i) || productChanged(draft, i)
          || draft.stored(LINES, i, unitField) == null;
      Optional<UnitInfo> unit = u.unit(unitId);
      if (draft.get(LINES, i, SalesInvoiceLine.CREDITED_LINE_ID.name()) instanceof Long lineId) {
        CreditedLine c = creditedLines.get(lineId);
        if (c != null && !unitId.equals(c.unitOfMeasureId())) {
          v.add(at + unitField, "UNIT_AS_SOLD", "a credited line stays in the unit it was sold in");
          continue;
        }
      } else if (newUnit) {
        if (unit.isEmpty()) {
          v.add(at + unitField, "NOT_A_PRODUCT_UNIT", "isn't a unit product " + p.productNo() + " is counted in",
              Validation.params("productNo", p.productNo()));
          continue;
        }
        if (!unit.get().isSellable()) {
          v.add(at + unitField, "NOT_SELLABLE", unit.get().code() + " isn't a unit product " + p.productNo()
              + " is sold in", Validation.params("productNo", p.productNo(), "code", unit.get().code()));
        } else if (!unit.get().isEnabled()) {
          v.add(at + unitField, "UNIT_DISABLED", "unit " + unit.get().code() + " is disabled",
              Validation.params("code", unit.get().code()));
        }
      }
      BigDecimal quantity = draft.decimal(LINES, i, quantityField);
      Object stored = draft.stored(LINES, i, quantityField);
      boolean newQuantity = !(stored instanceof BigDecimal q) || quantity == null || q.compareTo(quantity) != 0;
      if (quantity != null && unit.isPresent() && (newUnit || newQuantity) && !unit.get().fits(quantity)) {
        v.add(at + quantityField, "TOO_MANY_DECIMALS", "must have at most " + unit.get().decimals()
            + " decimals in " + unit.get().code(), Validation.params("scale", unit.get().decimals(),
                "code", unit.get().code()));
      }
    }
  }

  /**
   * The stock rules a save checks (§30.8): an inventory line's quantity above
   * zero; a credited line only on a credit note of an invoice, a line of that
   * invoice, of the same product; a location newly named enabled, and
   * sellable on an invoice (one already saved may stay: posting checks it).
   */
  private void checkStock(UnitOfWork uow, RequestContext rc, Draft draft, Validation v,
      Map<Long, ProductInfo> products) {
    boolean creditNote = isCreditNote(draft);
    Optional<PostingInvoice> credited = credited(uow, rc, draft);
    Map<Long, CreditedLine> creditedLines = creditedLines(uow, rc, draft, credited);
    String creditedField = SalesInvoiceLine.CREDITED_LINE_ID.name();
    for (int i = 0; i < draft.size(LINES); i++) {
      String at = LINES + "[" + i + "].";
      ProductInfo p = draft.get(LINES, i, SalesInvoiceLine.PRODUCT_ID.name()) instanceof Long id
          ? products.get(id)
          : null;
      BigDecimal quantity = draft.decimal(LINES, i, SalesInvoiceLine.QUANTITY.name());
      if (SalesStockService.movesStock(p, creditNote, returnToStock(draft, i), quantity) && quantity.signum() < 0) {
        v.add(at + SalesInvoiceLine.QUANTITY.name(), "MUST_BE_POSITIVE", "an inventory product's quantity must "
            + "be above zero: take stock back with a credit note");
      }
      if (!(draft.get(LINES, i, creditedField) instanceof Long lineId)) {
        if (draft.get(LINES, i, SalesInvoiceLine.CREDIT_KIND.name()) != null) {
          v.add(at + SalesInvoiceLine.CREDIT_KIND.name(), "CREDITED_LINE_REQUIRED", "only a line naming the line "
              + "it credits has a kind of credit");
        }
        continue;
      }
      if (!isPriceCredit(draft, i)) {
        // a RETURN is credited as it was sold, its discounts with it
        for (String f : List.of(SalesInvoiceLine.DISCOUNT_PERCENT.name(), SalesInvoiceLine.DISCOUNT_AMOUNT.name())) {
          if (draft.get(LINES, i, f) != null) {
            v.add(at + f, "NOT_APPLICABLE", "a line returning units is credited at what they were sold for");
          }
        }
      }
      if (!creditNote) {
        v.add(at + creditedField, "NOT_A_CREDIT_NOTE", "only a credit note credits an invoice line");
      } else if (draft.get(SalesInvoice.CREDITED_INVOICE_ID.name()) == null) {
        v.add(at + creditedField, "CREDITED_INVOICE_REQUIRED", "name the invoice this credit note credits first");
      } else if (credited.isPresent() && !creditedLines.containsKey(lineId)) {
        v.add(at + creditedField, "NOT_A_LINE_OF_THE_INVOICE", "the line credited isn't a line of the credited "
            + "invoice");
      } else if (creditedLines.get(lineId) instanceof CreditedLine c && p != null
          && !Long.valueOf(p.id()).equals(c.productId())) {
        v.add(at + creditedField, "CREDITED_LINE_OTHER_PRODUCT",
            "line " + c.lineNo() + " of the invoice is another product",
            Validation.params("lineNo", c.lineNo()));
      }
    }
    String locationField = SalesInvoice.LOCATION_ID.name();
    if (draft.get(locationField) instanceof Long id && !id.equals(draft.stored(locationField))) {
      LocationInfo location = inventory.locations(uow, rc.companyId(), List.of(id)).get(id);
      if (location != null && !location.isEnabled()) {
        v.add(locationField, "LOCATION_DISABLED", "location " + location.code() + " is disabled",
            Validation.params("code", location.code()));
      } else if (location != null && !creditNote && !location.isSellable()) {
        v.add(locationField, "LOCATION_NOT_SELLABLE", "location " + location.code() + " doesn't sell",
            Validation.params("code", location.code()));
      }
    }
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
    Map<Long, Employee> employees = staff.employees(uow, rc.companyId(), new LinkedHashSet<>(named.values()));
    named.forEach((at, id) -> {
      Employee e = employees.get(id);
      if (e != null && !e.isEnabled()) {
        v.add(at, "SALES_STAFF_DISABLED", "sales staff " + e.employeeNo() + " is disabled",
            Validation.params("code", e.employeeNo()));
      }
    });
  }

  /**
   * The draft's tax exemption (§19.7): a type that exists, enabled when newly
   * chosen (a draft may keep one disabled since: posting refuses it); a
   * number or a holder needs a type. A missing number the type requires is
   * posting's refusal: a draft may wait for it.
   */
  private void checkTaxExemption(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    String field = SalesInvoice.TAX_EXEMPTION_CODE.name();
    if (!(draft.get(field) instanceof String code)) {
      if (draft.get(SalesInvoice.TAX_EXEMPTION_NUMBER.name()) != null
          || draft.get(SalesInvoice.TAX_EXEMPTION_HOLDER.name()) != null) {
        v.add(field, "REQUIRED", "a tax exemption's number or holder needs its type");
      }
      return;
    }
    Optional<TaxApi.Exemption> found = taxes.exemption(uow, rc.companyId(), code);
    if (found.isEmpty()) {
      v.add(field, "UNKNOWN_TAX_EXEMPTION", "no tax exemption type " + code, Validation.params("code", code));
    } else if (!found.get().enabled() && !code.equals(draft.stored(field)) && credited(uow, rc, draft).isEmpty()) {
      v.add(field, "TAX_EXEMPTION_DISABLED", "tax exemption " + code + " is disabled",
          Validation.params("code", code));
    }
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

  /** The posted invoice a credit note credits, when it names one. */
  private Optional<PostingInvoice> credited(UnitOfWork uow, RequestContext rc, Draft draft) {
    return isCreditNote(draft) && draft.get(SalesInvoice.CREDITED_INVOICE_ID.name()) instanceof Long id
        ? findInvoice.execute(uow, new FindInvoiceOperation.Input(rc.companyId(), id, false))
        : Optional.empty();
  }

  /**
   * The lines of the invoice a credit note credits, by id; none when the draft
   * names none.
   */
  private Map<Long, CreditedLine> creditedLines(UnitOfWork uow, RequestContext rc, Draft draft,
      Optional<PostingInvoice> credited) {
    boolean any = false;
    for (int i = 0; i < draft.size(LINES) && !any; i++) {
      any = draft.get(LINES, i, SalesInvoiceLine.CREDITED_LINE_ID.name()) instanceof Long;
    }
    return any && credited.isPresent()
        ? loadCreditedLines.execute(uow, new LoadCreditedLinesOperation.Input(rc.companyId(), credited.get().id()))
        : Map.of();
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
