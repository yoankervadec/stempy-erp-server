package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Currency;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Availability;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.AvailabilityRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteAvailability;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.SiteInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductUnits;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.UnitInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCartRepository.CartStore;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindCartStoreOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindOrderToPayOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadLinesToCopyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.LineToCopy;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.LoadReturnOriginalsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Price;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi;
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
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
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
 * The cart's rules (docs/ARCHITECTURE.md §33.4), on the whole cart as it
 * would be saved, on every change made at the till.
 *
 * <p>
 * calculate: a new cart takes the company's base currency, its store's place
 * of supply (the store site's province) and default location, and its
 * opener as the sales staff. Each line takes from its product the
 * description and the tax category; its unit is the one it names (a scan's),
 * else the product's sales unit, with that unit's conversion to the stock
 * unit, kept while the unit stays (§33.17). Its list price is the product's
 * on the business date (the company's today), PricingApi's, else its current
 * one, per the price unit, converted to the line's unit to the cent
 * (ProductUnits.priceIn); a line changing unit is priced again, an override
 * dropped unless the same request gives the price. Every save
 * prices again: a cart resumed the next day takes that day's prices. The
 * unit price is the list price, unless the line has a price override reason
 * code (or the request changes the unit price, which validate then asks a
 * reason for): an override stays through later saves until its reason is
 * cleared (§32.5, step 4f). A line's discount is taken off quantity x unit
 * price, then the cart's discount is spread over the lines in proportion
 * (Discounts); the line amount is what is left, rounded; taxes through
 * TaxApi on it; totals.
 * Warnings: taxes that can't be computed (PLACE_OF_SUPPLY_REQUIRED, the tax
 * engine's codes), stock not available at the store (NOT_AVAILABLE, never
 * blocking: the customer holds it). RETURN lines are CartReturns': priced
 * from the line they bring back, with its taxes, negative, outside the
 * discounts, TaxApi and the availability. A RETURN line without a receipt
 * (no returnOfLineId, §33.15 step 5b) takes its product's description, unit
 * and tax category, the lowest regular price of the store's last
 * no_receipt_price_days (PricingApi.lowestPrices, else the product's current
 * price) and today's taxes, in a TaxApi call of its own (as its credit note
 * will be taxed), negative; no discount, no share of the cart's.
 * PRICE_ADJUSTMENT lines are CartReturns' too (§33.15 step 5c).
 *
 * <p>
 * A past price (§33.10, step 5c): a SALE line with a priceDate takes its list
 * price on that date (PricingApi.price), not today's; it stays through every
 * save, a resume included, until the date is cleared. A priceDate of today
 * is cleared (today's price is the list price), and so is a past price
 * reason without a date.
 *
 * <p>
 * A quoted line (§33.15 step 9c, quotedOn): a SALE line of a cart saved as a
 * quote keeps its list price as saved then, on every later save, the
 * quote's conversion into a sale included, whatever today's or the past
 * date's price; a new unit or another price date prices it again, and it is
 * no longer quoted. A cart that has lost its location and place of supply (a
 * quote resumed at another store) takes its store's again.
 *
 * <p>
 * validate: a quantity above zero; a product newly put on a line enabled
 * (PRODUCT_DISABLED) and priced in the cart's currency (NOT_PRICED); a unit
 * newly chosen one of the product's (NOT_A_PRODUCT_UNIT), sellable
 * (NOT_SELLABLE) and enabled (UNIT_DISABLED); a quantity newly given, or of
 * a unit newly chosen, within the unit's decimals (TOO_MANY_DECIMALS); a
 * customer or sales staff member newly named enabled (CUSTOMER_DISABLED,
 * SALES_STAFF_DISABLED); discounts and overrides well formed, each with an
 * enabled reason code of its kind (CartDiscounts). Limits are not checked
 * here: PosCartService checks them after the save, against the cashier's
 * POS role, and records an approval (CartLimits). A quote (isQuote) needs a
 * customer other than the store's walk-in (customerId:
 * QUOTE_CUSTOMER_REQUIRED) and holds sale lines only (lines[i].lineKind,
 * accountPayment: NOT_IN_A_QUOTE). An order (isOrder, §33.15 step 9d1): see
 * fillOrder and checkOrder.
 *
 * <p>
 * Only an OPEN cart changes: anything else is locked.
 */
public class CartCalculationService implements DocumentRules {

  static final String LINES = PosTransaction.LINES_REL.name();

  private static final Map<TaxKind, String> KIND_FIELDS = new EnumMap<>(TaxKind.class);

  static {
    KIND_FIELDS.put(TaxKind.GST, PosTransaction.GST_AMOUNT.name());
    KIND_FIELDS.put(TaxKind.HST, PosTransaction.HST_AMOUNT.name());
    KIND_FIELDS.put(TaxKind.QST, PosTransaction.QST_AMOUNT.name());
    KIND_FIELDS.put(TaxKind.PST, PosTransaction.PST_AMOUNT.name());
  }

  private final ItemsApi items;
  private final PricingApi pricing;
  private final TaxApi taxes;
  private final CustomersApi customers;
  private final StaffApi staff;
  private final InventoryApi inventory;
  private final CompanyApi company;
  private final FindCartStoreOperation findStore;
  private final CartDiscounts discounts;
  private final CartReturns returns;
  private final FindOrderToPayOperation findOrder;
  private final LoadLinesToCopyOperation loadCopies;

  public CartCalculationService(ItemsApi items, PricingApi pricing, TaxApi taxes, CustomersApi customers,
      StaffApi staff, InventoryApi inventory, CompanyApi company, SalesApi sales, FindCartStoreOperation findStore,
      LoadReturnOriginalsOperation loadReturnOriginals, FindOrderToPayOperation findOrder,
      LoadLinesToCopyOperation loadCopies) {
    this.findOrder = findOrder;
    this.loadCopies = loadCopies;
    this.items = items;
    this.pricing = pricing;
    this.taxes = taxes;
    this.customers = customers;
    this.staff = staff;
    this.inventory = inventory;
    this.company = company;
    this.findStore = findStore;
    this.discounts = new CartDiscounts(pricing);
    this.returns = new CartReturns(sales, inventory, (uow, companyId, ids) -> loadReturnOriginals.execute(uow,
        new LoadReturnOriginalsOperation.Input(companyId, ids)), this::todaysPrices);
  }

  /**
   * Today's price of each product priced in the cart's currency, PricingApi's,
   * else its current one, per its price unit, with that unit's conversion.
   */
  private Map<Long, CartReturns.TodaysPrice> todaysPrices(UnitOfWork uow, RequestContext rc,
      Collection<Long> productIds, Long currencyId) {
    Map<Long, CartReturns.TodaysPrice> out = new LinkedHashMap<>();
    if (productIds.isEmpty() || currencyId == null) {
      return out;
    }
    Set<Long> ids = new LinkedHashSet<>(productIds);
    Map<Long, ProductInfo> products = items.products(uow, rc.companyId(), ids);
    Map<Long, ProductUnits> units = items.units(uow, rc.companyId(), ids);
    Map<Long, Price> prices = pricing.prices(uow, rc.companyId(), ids, rc.today());
    products.forEach((id, p) -> {
      if (p.currencyId() == currencyId) {
        Price dated = prices.get(id);
        BigDecimal price = dated != null ? dated.unitPrice() : p.unitAmount();
        ProductUnits u = units.get(id);
        if (price != null) {
          out.put(id, new CartReturns.TodaysPrice(price, u == null ? UnitConversion.ONE : u.price().conversion()));
        }
      }
    });
    return out;
  }

  // ---- record rules ----

  @Override
  public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return open(row) ? Set.of() : Set.of(RecordRules.ALL);
  }

  @Override
  public boolean canUpdate(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return open(row);
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return false; // voided, never deleted
  }

  private static boolean open(Map<String, Object> row) {
    return TransactionStatus.OPEN.name().equals(String.valueOf(row.get(PosTransaction.STATUS.name())));
  }

  // ---- calculate ----

  @Override
  public void calculate(UnitOfWork uow, RequestContext rc, Draft draft) {
    if (draft.get(PosTransaction.PICKUP_ORDER_ID.name()) instanceof Long) {
      // a pickup (§33.15 step 9e): its amounts are its invoices' as the pickup route quoted them; due, the rest
      BigDecimal pickupTotal = draft.decimal(PosTransaction.PICKUP_TOTAL.name());
      BigDecimal applied = draft.decimal(PosTransaction.DEPOSIT_APPLIED.name());
      draft.currency(PosTransaction.TOTAL.name()).ifPresent(c -> draft.set(PosTransaction.TOTAL.name(),
          Money.of(pickupTotal.subtract(applied == null ? BigDecimal.ZERO : applied), c)));
      return;
    }
    // a change of a customer order (§33.15 steps 9f1, 9f2): its lines are the order's, at its store's site,
    // taxed where the order is supplied (the order-change route set the cart's place, exemption and location)
    Long changeOrderId = draft.get(PosTransaction.CHANGE_ORDER_ID.name()) instanceof Long o ? o : null;
    boolean change = changeOrderId != null;
    Optional<SiteInfo> site = change ? orderSite(uow, rc, changeOrderId) : site(uow, rc, draft);
    if (draft.get(PosTransaction.CURRENCY_ID.name()) == null) {
      company.baseCurrencyId(uow, rc.companyId()).ifPresent(id -> draft.set(PosTransaction.CURRENCY_ID.name(), id));
    }
    boolean moved = draft.id().isPresent() && draft.get(PosTransaction.LOCATION_ID.name()) == null
        && draft.get(PosTransaction.PLACE_OF_SUPPLY.name()) == null; // a quote resumed at another store
    if (!change && (draft.id().isEmpty() || moved)) {
      site.ifPresent(s -> {
        draft.set(PosTransaction.PLACE_OF_SUPPLY.name(), s.placeOfSupply());
        draft.set(PosTransaction.LOCATION_ID.name(), s.defaultLocationId());
      });
    }
    if (draft.id().isEmpty()) {
      if (draft.get(PosTransaction.SALES_STAFF_ID.name()) == null) {
        draft.set(PosTransaction.SALES_STAFF_ID.name(), draft.get(PosTransaction.OPENED_BY_EMPLOYEE_ID.name()));
      }
    }
    if (!change) {
      fillOrder(uow, rc, draft, site);
    }
    if (draft.get(PosTransaction.DEPOSIT_ORDER_ID.name()) instanceof Long orderId
        && draft.get(PosTransaction.CUSTOMER_ID.name()) == null) { // a deposit: the order's customer
      findOrder.execute(uow, new FindOrderToPayOperation.Input(rc.companyId(), orderId, false))
          .ifPresent(o -> draft.set(PosTransaction.CUSTOMER_ID.name(), o.customerId()));
    }
    fillTaxExemption(uow, rc, draft);
    Optional<Currency> currency = draft.currency(PosTransaction.TOTAL.name());
    CartReturns.Priced returned = returns.price(uow, rc, draft);
    CartReturns.fill(draft, returned, draft.get(PosTransaction.LOCATION_ID.name()));
    Map<Long, ProductInfo> products = products(uow, rc, draft);
    Map<Long, ProductUnits> units = products.isEmpty() ? Map.of()
        : items.units(uow, rc.companyId(), products.keySet());
    Map<Long, Price> prices = products.isEmpty() ? Map.of()
        : pricing.prices(uow, rc.companyId(), products.keySet(), rc.today());
    Map<Long, Price> lowest = lowestPrices(uow, rc, draft, products);
    Map<LocalDate, Map<Long, Price>> past = pastPrices(uow, rc, draft, products);
    Long currencyId = draft.get(PosTransaction.CURRENCY_ID.name()) instanceof Long id ? id : null;
    Map<Long, LineToCopy> copies = change ? copies(uow, rc, draft) : Map.of();
    for (int i = 0; i < draft.size(LINES); i++) {
      draft.set(LINES, i, PosTransactionLine.LINE_NO.name(), (long) i + 1);
      ProductInfo p = product(draft, i, products);
      LineToCopy copy = draft.get(LINES, i, PosTransactionLine.REPLACES_ORDER_LINE_ID.name()) instanceof Long r
          ? copies.get(r) : null;
      if (p != null && copy != null) {
        fillReplacement(draft, i, copy);
      } else if (p != null && CartReturns.isNoReceipt(draft, i)) {
        fillNoReceipt(draft, i, p, units.get(p.id()), lowest.get(p.id()), currencyId);
      } else if (p != null && !CartReturns.isCredit(draft, i)) {
        LocalDate on = pastPriceDate(draft, i, rc.today());
        fillLine(draft, i, p, units.get(p.id()), on == null ? prices.get(p.id())
            : past.getOrDefault(on, Map.of()).get(p.id()), currencyId, quoted(draft, i));
      }
    }
    if (currency.isEmpty()) {
      return; // no currency: nothing to compute
    }
    Money subtotal = Money.zero(currency.get());
    // each line's quantity x price less its own discount, then the cart's discount spread over them (§32.5)
    List<Money> afterLine = new ArrayList<>();
    Money lineDiscounts = subtotal;
    for (int i = 0; i < draft.size(LINES); i++) {
      Money gross = CartReturns.isCredit(draft, i) ? null : CartDiscounts.gross(draft, i);
      if (gross == null) {
        afterLine.add(null);
        continue;
      }
      Money off = Discounts.discount(gross, draft.decimal(LINES, i, PosTransactionLine.DISCOUNT_PERCENT.name()),
          draft.decimal(LINES, i, PosTransactionLine.DISCOUNT_AMOUNT.name()));
      lineDiscounts = lineDiscounts.plus(off);
      afterLine.add(gross.minus(off));
    }
    // a line replacing one of the order's keeps its share of the order's discount as taken (step 9f2)
    List<Money> spreadable = new ArrayList<>(afterLine);
    Map<Integer, Money> fixedShares = new HashMap<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      LineToCopy copy = draft.get(LINES, i, PosTransactionLine.REPLACES_ORDER_LINE_ID.name()) instanceof Long r
          ? copies.get(r) : null;
      if (copy != null && afterLine.get(i) != null) {
        spreadable.set(i, null);
        Money share = Money.of(copy.orderDiscountAmount() == null ? BigDecimal.ZERO : copy.orderDiscountAmount(),
            currency.get());
        fixedShares.put(i, share);
      }
    }
    Money orderDiscount = Discounts.discount(Discounts.positiveTotal(subtotal, spreadable),
        draft.decimal(PosTransaction.DISCOUNT_PERCENT.name()), draft.decimal(PosTransaction.DISCOUNT_AMOUNT.name()));
    List<Money> shares = new ArrayList<>(Discounts.spread(orderDiscount, spreadable));
    fixedShares.forEach(shares::set);
    draft.set(PosTransaction.LINE_DISCOUNT_TOTAL.name(), lineDiscounts);
    // the cart's own discount: the shares kept are the order's, approved when it was taken (the limits read this)
    draft.set(PosTransaction.ORDER_DISCOUNT_TOTAL.name(), orderDiscount);
    List<TaxLine> taxLines = new ArrayList<>();
    List<TaxLine> noReceiptLines = new ArrayList<>(); // what they credit, above zero: taxed as their credit note
    Map<String, Boolean> categories = new HashMap<>();
    Map<TaxKind, Money> byKind = new EnumMap<>(TaxKind.class);
    for (int i = 0; i < draft.size(LINES); i++) {
      if (CartReturns.isNoReceipt(draft, i)) {
        Money credited = CartDiscounts.gross(draft, i);
        draft.set(LINES, i, PosTransactionLine.ORDER_DISCOUNT_AMOUNT.name(), Money.zero(currency.get()));
        draft.set(LINES, i, PosTransactionLine.LINE_AMOUNT.name(), credited == null ? null : credited.negate());
        draft.set(LINES, i, PosTransactionLine.TAX_AMOUNT.name(), Money.zero(currency.get()));
        if (credited == null) {
          continue;
        }
        subtotal = subtotal.minus(credited);
        if (draft.get(LINES, i, PosTransactionLine.TAX_CATEGORY_CODE.name()) instanceof String category
            && categories.computeIfAbsent(category, c -> taxes.isCategory(uow, rc.companyId(), c))) {
          noReceiptLines.add(new TaxLine(String.valueOf(i), credited, category));
        }
        continue;
      }
      if (CartReturns.isCredit(draft, i)) {
        Money amount = CartReturns.amounts(draft, i, returned, currency.get(), byKind);
        if (amount != null) {
          subtotal = subtotal.plus(amount);
        }
        continue;
      }
      if (afterLine.get(i) == null) {
        continue;
      }
      Money amount = afterLine.get(i).minus(shares.get(i));
      draft.set(LINES, i, PosTransactionLine.ORDER_DISCOUNT_AMOUNT.name(), shares.get(i));
      draft.set(LINES, i, PosTransactionLine.LINE_AMOUNT.name(), amount);
      draft.set(LINES, i, PosTransactionLine.TAX_AMOUNT.name(), Money.zero(currency.get()));
      subtotal = subtotal.plus(amount);
      if (draft.get(LINES, i, PosTransactionLine.TAX_CATEGORY_CODE.name()) instanceof String category
          && categories.computeIfAbsent(category, c -> taxes.isCategory(uow, rc.companyId(), c))) {
        taxLines.add(new TaxLine(String.valueOf(i), amount, category));
      }
    }
    Money taxTotal = CartReturns.taxTotal(draft, returned, currency.get());
    Optional<TaxResult> result = taxes(uow, rc, draft, currency.get(), taxLines);
    if (result.isPresent()) {
      taxTotal = taxTotal.plus(result.get().taxTotal());
      for (RateTotal rate : result.get().rates()) {
        byKind.merge(rate.rate().kind(), rate.tax(), Money::plus);
      }
      result.get().lines().forEach(l -> draft.set(LINES, Integer.parseInt(l.key()),
          PosTransactionLine.TAX_AMOUNT.name(), l.taxTotal()));
    }
    Optional<TaxResult> noReceipt = taxes(uow, rc, draft, currency.get(), noReceiptLines);
    if (noReceipt.isPresent()) {
      taxTotal = taxTotal.minus(noReceipt.get().taxTotal());
      for (RateTotal rate : noReceipt.get().rates()) {
        byKind.merge(rate.rate().kind(), rate.tax().negate(), Money::plus);
      }
      noReceipt.get().lines().forEach(l -> draft.set(LINES, Integer.parseInt(l.key()),
          PosTransactionLine.TAX_AMOUNT.name(), l.taxTotal().negate()));
    }
    Money zero = Money.zero(currency.get());
    KIND_FIELDS.forEach((kind, field) -> draft.set(field, byKind.getOrDefault(kind, zero)));
    draft.set(PosTransaction.SUBTOTAL.name(), subtotal);
    draft.set(PosTransaction.TAX_TOTAL.name(), taxTotal);
    Money total = subtotal.plus(taxTotal);
    // a payment on account (step 7d), a deposit on an order (step 9d2): no lines, the amount is the total
    for (String f : List.of(PosTransaction.ACCOUNT_PAYMENT.name(), PosTransaction.ORDER_PAYMENT.name())) {
      if (draft.decimal(f) != null) {
        total = total.plus(Money.of(draft.decimal(f), currency.get()));
      }
    }
    if (change) {
      total = changeDue(draft, total);
    }
    draft.set(PosTransaction.TOTAL.name(), total);
    site.ifPresent(s -> availability(uow, rc, draft, s, products));
  }

  /**
   * A change's total (§33.15 steps 9f1, 9f2): the order's open lines it
   * leaves, plus its own lines, less the order's deposits held, as the
   * order-change route saw them. Above zero, what is left to pay on the
   * order: what is paid now is a deposit. Below zero, what the deposits hold
   * beyond: refunded (depositRefund, the total) or, with a transferOrderId,
   * transferred (transferAmount, the total zero).
   */
  private static Money changeDue(Draft draft, Money lines) {
    BigDecimal open = draft.decimal(PosTransaction.CHANGE_OPEN_TOTAL.name());
    BigDecimal held = draft.decimal(PosTransaction.CHANGE_DEPOSITS_HELD.name());
    Money due = lines.plus(Money.of(open == null ? BigDecimal.ZERO : open, lines.currency()))
        .minus(Money.of(held == null ? BigDecimal.ZERO : held, lines.currency())).rounded();
    boolean transfer = draft.get(PosTransaction.TRANSFER_ORDER_ID.name()) instanceof Long;
    Money excess = due.amount().signum() < 0 ? due.negate() : null;
    draft.set(PosTransaction.DEPOSIT_REFUND.name(), excess != null && !transfer ? excess : null);
    draft.set(PosTransaction.TRANSFER_AMOUNT.name(), excess != null && transfer ? excess : null);
    return excess != null && transfer ? Money.zero(lines.currency()) : due;
  }

  /** The order lines the change cart's lines replace, by id. */
  private Map<Long, LineToCopy> copies(UnitOfWork uow, RequestContext rc, Draft draft) {
    Set<Long> ids = new LinkedHashSet<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      if (draft.get(LINES, i, PosTransactionLine.REPLACES_ORDER_LINE_ID.name()) instanceof Long r) {
        ids.add(r);
      }
    }
    return ids.isEmpty() ? Map.of() : loadCopies.execute(uow, new LoadLinesToCopyOperation.Input(rc.companyId(),
        ids));
  }

  /**
   * A line replacing one of the order's (§33.15 step 9f2): its description,
   * unit, conversion, tax category and list price the line's as taken; its
   * price as taken unless the cashier gives another (an override against
   * that list price, the usual limits and reason), its discounts as given.
   */
  private static void fillReplacement(Draft draft, int i, LineToCopy copy) {
    draft.set(LINES, i, PosTransactionLine.DESCRIPTION.name(), copy.description());
    draft.set(LINES, i, PosTransactionLine.LINE_KIND.name(), LineKind.SALE);
    if (draft.get(LINES, i, PosTransactionLine.UNIT_OF_MEASURE_ID.name()) == null) {
      draft.set(LINES, i, PosTransactionLine.UNIT_OF_MEASURE_ID.name(), copy.unitOfMeasureId());
    }
    draft.set(LINES, i, PosTransactionLine.UNIT_QUANTITY.name(), copy.unitQuantity());
    draft.set(LINES, i, PosTransactionLine.STOCK_QUANTITY.name(), copy.stockQuantity());
    draft.set(LINES, i, PosTransactionLine.TAX_CATEGORY_CODE.name(), copy.taxCategoryCode());
    draft.set(LINES, i, PosTransactionLine.PRICE_UNIT_PRICE.name(), copy.listPrice());
    draft.set(LINES, i, PosTransactionLine.LIST_PRICE.name(), copy.listPrice());
    BigDecimal given = draft.decimal(LINES, i, PosTransactionLine.UNIT_PRICE.name());
    BigDecimal price = given != null ? given : copy.unitPrice();
    draft.set(LINES, i, PosTransactionLine.UNIT_PRICE.name(), price);
    if (given == null) { // the copy just made: the line's override and discounts as taken
      draft.set(LINES, i, PosTransactionLine.PRICE_OVERRIDE_REASON_CODE.name(), copy.priceOverrideReasonCode());
      draft.set(LINES, i, PosTransactionLine.DISCOUNT_PERCENT.name(), copy.discountPercent());
      draft.set(LINES, i, PosTransactionLine.DISCOUNT_AMOUNT.name(), copy.discountPercent() != null ? null
          : copy.discountAmount());
      draft.set(LINES, i, PosTransactionLine.DISCOUNT_REASON_CODE.name(), copy.discountReasonCode());
    }
    if (copy.listPrice() != null && price != null && price.compareTo(copy.listPrice()) == 0) {
      draft.set(LINES, i, PosTransactionLine.PRICE_OVERRIDE_REASON_CODE.name(), (Object) null);
    }
  }

  /** The site of the store that took the order: a change's lines come from there. */
  private Optional<SiteInfo> orderSite(UnitOfWork uow, RequestContext rc, long orderId) {
    return findOrder.execute(uow, new FindOrderToPayOperation.Input(rc.companyId(), orderId, false))
        .flatMap(o -> findStore.execute(uow, new FindCartStoreOperation.Input(rc.companyId(), o.storeId())))
        .map(s -> inventory.sites(uow, rc.companyId(), List.of(s.siteId())).get(s.siteId()));
  }

  /** The header fields only an order takes (§33.15 step 9d1). */
  static final List<String> ORDER_FIELDS = List.of(PosTransaction.FULFILLMENT.name(),
      PosTransaction.REQUESTED_DATE.name(), PosTransaction.DELIVERY_ADDRESS_LINE1.name(),
      PosTransaction.DELIVERY_ADDRESS_LINE2.name(), PosTransaction.DELIVERY_CITY.name(),
      PosTransaction.DELIVERY_PROVINCE_CODE.name(), PosTransaction.DELIVERY_POSTAL_CODE.name(),
      PosTransaction.DELIVERY_COUNTRY_CODE.name());
  private static final List<String> ADDRESS_FIELDS = ORDER_FIELDS.subList(2, ORDER_FIELDS.size());

  /**
   * An order's (§33.15 step 9d1): picked up unless delivered; a delivery
   * without an address takes its customer's; a delivery is supplied where it
   * goes (its province), anything else at the store. Switched back to a sale,
   * the cart drops what only an order takes, its sale lines' sources
   * included, unless this request gives them (validate then refuses them).
   */
  private void fillOrder(UnitOfWork uow, RequestContext rc, Draft draft, Optional<SiteInfo> site) {
    boolean order = Boolean.TRUE.equals(draft.get(PosTransaction.IS_ORDER.name()));
    String place = site.map(SiteInfo::placeOfSupply).orElse(null);
    if (!order) {
      for (String f : ORDER_FIELDS) {
        if (draft.get(f) != null && Objects.equals(draft.get(f), draft.stored(f))) {
          draft.set(f, (Object) null);
        }
      }
      for (int i = 0; i < draft.size(LINES); i++) {
        Object location = draft.get(LINES, i, PosTransactionLine.LOCATION_ID.name());
        if (!CartReturns.isCredit(draft, i) && location != null
            && location.equals(draft.stored(LINES, i, PosTransactionLine.LOCATION_ID.name()))) {
          draft.set(LINES, i, PosTransactionLine.LOCATION_ID.name(), (Object) null);
        }
      }
    } else {
      if (draft.get(PosTransaction.FULFILLMENT.name()) == null) {
        draft.set(PosTransaction.FULFILLMENT.name(), Fulfillment.PICKUP);
      }
      if (isDelivery(draft)) {
        boolean noAddress = ADDRESS_FIELDS.stream().allMatch(f -> draft.get(f) == null);
        if (noAddress && draft.get(PosTransaction.CUSTOMER_ID.name()) instanceof Long customerId) {
          customers.customer(uow, rc.companyId(), customerId).ifPresent(c -> {
            draft.set(PosTransaction.DELIVERY_ADDRESS_LINE1.name(), c.addressLine1());
            draft.set(PosTransaction.DELIVERY_ADDRESS_LINE2.name(), c.addressLine2());
            draft.set(PosTransaction.DELIVERY_CITY.name(), c.city());
            draft.set(PosTransaction.DELIVERY_PROVINCE_CODE.name(), c.provinceCode());
            draft.set(PosTransaction.DELIVERY_POSTAL_CODE.name(), c.postalCode());
            draft.set(PosTransaction.DELIVERY_COUNTRY_CODE.name(), c.countryCode());
          });
        }
        place = deliveryPlace(draft);
      }
    }
    if (site.isPresent() || order) {
      draft.set(PosTransaction.PLACE_OF_SUPPLY.name(), place);
    }
  }

  static boolean isDelivery(Draft draft) {
    Object f = draft.get(PosTransaction.FULFILLMENT.name());
    return f == Fulfillment.DELIVERY || Fulfillment.DELIVERY.name().equals(f);
  }

  /** Where a delivery is supplied: "CA-" and its province in Canada (no country: Canada); else none. */
  static String deliveryPlace(Draft draft) {
    Object province = draft.get(PosTransaction.DELIVERY_PROVINCE_CODE.name());
    Object country = draft.get(PosTransaction.DELIVERY_COUNTRY_CODE.name());
    return province instanceof String p && !p.isBlank() && (country == null || "CA".equals(country))
        ? "CA-" + p.strip().toUpperCase(Locale.ROOT) : null;
  }

  /**
   * The customer's tax exemption on file (§19.7), when it holds today and its
   * type is enabled: on a new cart that names none, and on a cart changing
   * customer that leaves its exemption as it was (the new customer's
   * replaces it, or none; the walk-in has none). One the cashier gives or
   * clears stays.
   */
  private void fillTaxExemption(UnitOfWork uow, RequestContext rc, Draft draft) {
    String code = PosTransaction.TAX_EXEMPTION_CODE.name();
    String number = PosTransaction.TAX_EXEMPTION_NUMBER.name();
    String customerField = PosTransaction.CUSTOMER_ID.name();
    boolean fill;
    if (draft.id().isEmpty()) {
      fill = draft.get(code) == null && draft.get(customerField) != null;
    } else {
      fill = !Objects.equals(draft.stored(customerField), draft.get(customerField))
          && Objects.equals(draft.get(code), draft.stored(code))
          && Objects.equals(draft.get(number), draft.stored(number));
    }
    if (!fill) {
      return;
    }
    Optional<CustomersApi.TaxExemptionOnFile> onFile = draft.get(customerField) instanceof Long id
        ? customers.customer(uow, rc.companyId(), id).flatMap(c -> c.taxExemptionOn(rc.today()))
            .filter(e -> taxes.exemption(uow, rc.companyId(), e.code()).filter(TaxApi.Exemption::enabled)
                .isPresent())
        : Optional.empty();
    if (onFile.isEmpty() && draft.id().isEmpty()) {
      return;
    }
    draft.set(code, onFile.map(CustomersApi.TaxExemptionOnFile::code).orElse(null));
    draft.set(number, onFile.map(CustomersApi.TaxExemptionOnFile::number).orElse(null));
    draft.set(PosTransaction.TAX_EXEMPTION_HOLDER.name(), (Object) null);
  }

  /**
   * A line's description, unit, conversion, tax category and price from its
   * product. The price is per the product's price unit, converted to the
   * line's unit and rounded to the cent when the units differ in size
   * (§33.17); the same size keeps the price as it is. A line changing unit is
   * priced again: its override goes unless the request gives the price too. A
   * product priced in another currency gets no price (validate refuses it).
   */
  private static void fillLine(Draft draft, int i, ProductInfo p, ProductUnits units, Price dated,
      Long currencyId, boolean quoted) {
    draft.set(LINES, i, PosTransactionLine.DESCRIPTION.name(), p.name());
    UnitConversion conversion = fillUnit(draft, i, p, units);
    draft.set(LINES, i, PosTransactionLine.TAX_CATEGORY_CODE.name(), p.taxCategoryCode());
    if (draft.get(LINES, i, PosTransactionLine.LINE_KIND.name()) == null) {
      draft.set(LINES, i, PosTransactionLine.LINE_KIND.name(), LineKind.SALE);
    }
    boolean priced = currencyId != null && currencyId == p.currencyId() && conversion != null;
    BigDecimal price;
    BigDecimal inLineUnit;
    if (quoted) { // the quote's price, as saved (step 9c)
      price = (BigDecimal) draft.stored(LINES, i, PosTransactionLine.PRICE_UNIT_PRICE.name());
      inLineUnit = (BigDecimal) draft.stored(LINES, i, PosTransactionLine.LIST_PRICE.name());
    } else {
      price = !priced ? null : dated != null ? dated.unitPrice() : p.unitAmount();
      inLineUnit = price == null || conversion == null ? null : conversion.priceFrom(price, priceUnit(units));
    }
    draft.set(LINES, i, PosTransactionLine.PRICE_UNIT_PRICE.name(), price);
    draft.set(LINES, i, PosTransactionLine.LIST_PRICE.name(), inLineUnit);
    BigDecimal given = draft.decimal(LINES, i, PosTransactionLine.UNIT_PRICE.name());
    Object storedPrice = draft.stored(LINES, i, PosTransactionLine.UNIT_PRICE.name());
    boolean newUnit = unitChanged(draft, i);
    boolean keep = inLineUnit != null && given != null && (newUnit ? changed(given, storedPrice)
        : hasText(draft.get(LINES, i, PosTransactionLine.PRICE_OVERRIDE_REASON_CODE.name()))
            || changed(given, storedPrice));
    if (newUnit && !keep) {
      // another unit, no price given with it: the new unit's list price
      draft.set(LINES, i, PosTransactionLine.PRICE_OVERRIDE_REASON_CODE.name(), (Object) null);
    }
    if (keep && given != null && inLineUnit != null && given.compareTo(inLineUnit) == 0) {
      // no override after all: the line follows the list price again
      keep = false;
      draft.set(LINES, i, PosTransactionLine.PRICE_OVERRIDE_REASON_CODE.name(), (Object) null);
    }
    draft.set(LINES, i, PosTransactionLine.UNIT_PRICE.name(), keep ? given : inLineUnit);
  }

  /**
   * A return without a receipt's description, unit, conversion and tax
   * category from its product, and its price: the lowest of the store's
   * window, else the product's current one (a product with no dated price),
   * per the price unit, in the line's unit; none in another currency
   * (validate refuses it). No list price: it is credited, not sold.
   */
  private static void fillNoReceipt(Draft draft, int i, ProductInfo p, ProductUnits units, Price lowest,
      Long currencyId) {
    draft.set(LINES, i, PosTransactionLine.DESCRIPTION.name(), p.name());
    UnitConversion conversion = fillUnit(draft, i, p, units);
    draft.set(LINES, i, PosTransactionLine.TAX_CATEGORY_CODE.name(), p.taxCategoryCode());
    boolean priced = currencyId != null && currencyId == p.currencyId() && conversion != null;
    BigDecimal price = !priced ? null : lowest != null ? lowest.unitPrice() : p.unitAmount();
    draft.set(LINES, i, PosTransactionLine.UNIT_PRICE.name(), price == null || conversion == null ? null
        : conversion.priceFrom(price, priceUnit(units)));
  }

  /**
   * The line's unit (the one it names, else the product's sales unit) and its
   * conversion to the stock unit: the line's own while it stays in the unit
   * it was saved in (§33.17: as when it was made), else the product's for
   * that unit; null for a unit the product isn't counted in (validate:
   * NOT_A_PRODUCT_UNIT).
   */
  private static UnitConversion fillUnit(Draft draft, int i, ProductInfo p, ProductUnits units) {
    String unitField = PosTransactionLine.UNIT_OF_MEASURE_ID.name();
    long unitId;
    if (draft.get(LINES, i, unitField) instanceof Long id) {
      unitId = id; // the client's: never set again (a new line's computed values are the server's)
    } else {
      unitId = p.salesUnitId();
      draft.set(LINES, i, unitField, unitId);
    }
    UnitConversion conversion;
    if (!unitChanged(draft, i) && draft.stored(LINES, i, PosTransactionLine.UNIT_QUANTITY.name()) != null) {
      conversion = UnitConversion.of(
          (BigDecimal) draft.stored(LINES, i, PosTransactionLine.UNIT_QUANTITY.name()),
          (BigDecimal) draft.stored(LINES, i, PosTransactionLine.STOCK_QUANTITY.name()));
    } else if (units == null) {
      conversion = unitId == p.unitOfMeasureId() ? UnitConversion.ONE : null;
    } else {
      conversion = units.unit(unitId).map(UnitInfo::conversion).orElse(null);
    }
    draft.set(LINES, i, PosTransactionLine.UNIT_QUANTITY.name(), conversion == null ? null
        : conversion.unitQuantity());
    draft.set(LINES, i, PosTransactionLine.STOCK_QUANTITY.name(), conversion == null ? null
        : conversion.stockQuantity());
    return conversion;
  }

  /**
   * A SALE line keeping its quoted price (step 9c): quoted, saved with a list
   * price, in the same unit and at the same price date as when saved. A
   * quoted line changing either is no longer quoted: it is priced again.
   */
  private static boolean quoted(Draft draft, int i) {
    String field = PosTransactionLine.QUOTED_ON.name();
    if (draft.get(LINES, i, field) == null) {
      return false;
    }
    boolean same = !unitChanged(draft, i)
        && draft.stored(LINES, i, PosTransactionLine.LIST_PRICE.name()) instanceof BigDecimal
        && Objects.equals(date(draft.get(LINES, i, PosTransactionLine.PRICE_DATE.name())),
            date(draft.stored(LINES, i, PosTransactionLine.PRICE_DATE.name())));
    if (!same) {
      draft.set(LINES, i, field, (Object) null);
    }
    return same;
  }

  private static LocalDate date(Object value) {
    return value instanceof LocalDate d ? d : value instanceof String s && !s.isBlank() ? LocalDate.parse(s) : null;
  }

  /** A line saved in another unit than the one it now names. */
  static boolean unitChanged(Draft draft, int i) {
    Object stored = draft.stored(LINES, i, PosTransactionLine.UNIT_OF_MEASURE_ID.name());
    return stored != null && !stored.equals(draft.get(LINES, i, PosTransactionLine.UNIT_OF_MEASURE_ID.name()));
  }

  private static UnitConversion priceUnit(ProductUnits units) {
    return units == null ? UnitConversion.ONE : units.price().conversion();
  }

  /**
   * The lowest price of each product returned without a receipt over the
   * store's last no_receipt_price_days, to today (§33.10).
   */
  private Map<Long, Price> lowestPrices(UnitOfWork uow, RequestContext rc, Draft draft,
      Map<Long, ProductInfo> products) {
    Set<Long> ids = new LinkedHashSet<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      ProductInfo p = product(draft, i, products);
      if (p != null && CartReturns.isNoReceipt(draft, i)) {
        ids.add(p.id());
      }
    }
    if (ids.isEmpty() || !(draft.get(PosTransaction.STORE_ID.name()) instanceof Long storeId)) {
      return Map.of();
    }
    int days = findStore.execute(uow, new FindCartStoreOperation.Input(rc.companyId(), storeId))
        .map(CartStore::noReceiptPriceDays).orElse(0);
    return pricing.lowestPrices(uow, rc.companyId(), ids, rc.today().minusDays(days), rc.today());
  }

  /**
   * A SALE line's past price date: null for today's price (PosCartService
   * clears a date of today, and its reason, in the body: the client's values
   * are written over what is computed here). A future date stays for
   * validate to refuse; so does a reason without a date.
   */
  private static LocalDate pastPriceDate(Draft draft, int i, LocalDate today) {
    Object value = draft.get(LINES, i, PosTransactionLine.PRICE_DATE.name());
    LocalDate date = value instanceof LocalDate d ? d : value instanceof String s && !s.isBlank()
        ? LocalDate.parse(s) : null;
    return date == null || date.equals(today) ? null : date;
  }

  /** Each past date's prices of the products on SALE lines priced on it (§33.10). */
  private Map<LocalDate, Map<Long, Price>> pastPrices(UnitOfWork uow, RequestContext rc, Draft draft,
      Map<Long, ProductInfo> products) {
    Map<LocalDate, Set<Long>> wanted = new LinkedHashMap<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      ProductInfo p = product(draft, i, products);
      Object value = draft.get(LINES, i, PosTransactionLine.PRICE_DATE.name());
      LocalDate date = value instanceof LocalDate d ? d : value instanceof String s && !s.isBlank()
          ? LocalDate.parse(s) : null;
      if (p != null && date != null && !CartReturns.isCredit(draft, i) && date.isBefore(rc.today())) {
        wanted.computeIfAbsent(date, d -> new LinkedHashSet<>()).add(p.id());
      }
    }
    Map<LocalDate, Map<Long, Price>> out = new HashMap<>();
    wanted.forEach((date, ids) -> out.put(date, pricing.prices(uow, rc.companyId(), ids, date)));
    return out;
  }

  /** A unit price the request set: none was stored, or another one. */
  private static boolean changed(BigDecimal given, Object stored) {
    return !(stored instanceof BigDecimal s) || s.compareTo(given) != 0;
  }

  static boolean hasText(Object o) {
    return o instanceof String s && !s.isBlank();
  }

  private Optional<TaxResult> taxes(UnitOfWork uow, RequestContext rc, Draft draft, Currency currency,
      List<TaxLine> lines) {
    if (lines.isEmpty()) {
      return Optional.empty();
    }
    String place = (String) draft.get(PosTransaction.PLACE_OF_SUPPLY.name());
    if (place == null) {
      draft.warn(PosTransaction.PLACE_OF_SUPPLY.name(), "PLACE_OF_SUPPLY_REQUIRED",
          "the store's site has no Canadian province: the taxes can't be calculated", Map.of());
      return Optional.empty();
    }
    try {
      Set<TaxKind> exempt = draft.get(PosTransaction.TAX_EXEMPTION_CODE.name()) instanceof String code
          ? taxes.exemption(uow, rc.companyId(), code).map(TaxApi.Exemption::kinds).orElse(Set.of())
          : Set.of();
      return Optional.of(taxes.calculate(uow, rc.companyId(), new TaxRequest(rc.today(), place, currency, lines,
          exempt)));
    } catch (ConflictException e) {
      draft.warn(PosTransaction.PLACE_OF_SUPPLY.name(), e.code(), e.getMessage(), e.params());
    } catch (ValidationFailedException e) {
      for (FieldError fe : e.fieldErrors()) {
        draft.warn(PosTransaction.PLACE_OF_SUPPLY.name(), fe.code(), fe.message(), fe.params());
      }
    }
    return Optional.empty();
  }

  /**
   * NOT_AVAILABLE on each line of an inventory product the store's site
   * doesn't have enough of, for all the cart's lines of it together, in the
   * stock unit. A warning only: the customer holds the goods.
   */
  private void availability(UnitOfWork uow, RequestContext rc, Draft draft, SiteInfo site,
      Map<Long, ProductInfo> products) {
    Map<Long, BigDecimal> wanted = new LinkedHashMap<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      ProductInfo p = product(draft, i, products);
      BigDecimal stock = stockQuantity(draft, i);
      if (p != null && !CartReturns.isCredit(draft, i) && p.isInventory() && stock != null && stock.signum() > 0) {
        wanted.merge(p.id(), stock, BigDecimal::add);
      }
    }
    if (wanted.isEmpty() || wanted.size() > 200) {
      return;
    }
    AvailabilityRequest request = AvailabilityRequest.at(site.id());
    for (Map.Entry<Long, BigDecimal> e : wanted.entrySet()) {
      request = request.product(e.getKey(), e.getValue().setScale(4, RoundingMode.HALF_UP));
    }
    Availability availability;
    try {
      availability = inventory.availability(uow, rc, request);
    } catch (ValidationFailedException e) {
      return; // nothing to warn about that the cart can act on
    }
    Map<Long, SiteAvailability> byProduct = new HashMap<>();
    for (SiteAvailability row : availability.rows()) {
      if (row.siteId() == site.id()) {
        byProduct.put(row.productId(), row);
      }
    }
    for (int i = 0; i < draft.size(LINES); i++) {
      ProductInfo p = CartReturns.isCredit(draft, i) ? null : product(draft, i, products);
      SiteAvailability row = p == null ? null : byProduct.get(p.id());
      if (p != null && row != null && !row.isAvailable()) {
        BigDecimal available = row.available().signum() > 0 ? row.available() : BigDecimal.ZERO; // oversold: none
        draft.warn(LINES + "[" + i + "]." + PosTransactionLine.QUANTITY.name(), "NOT_AVAILABLE",
            (available.signum() == 0 ? "none" : "only " + available.stripTrailingZeros().toPlainString()) + " of "
                + p.productNo() + " available at " + site.code(),
            Map.of("productNo", p.productNo(), "available", available, "siteCode", site.code()));
      }
    }
  }

  /** The line's quantity in the product's stock unit: quantity x stockQuantity / unitQuantity. */
  private static BigDecimal stockQuantity(Draft draft, int i) {
    BigDecimal quantity = draft.decimal(LINES, i, PosTransactionLine.QUANTITY.name());
    BigDecimal unit = draft.decimal(LINES, i, PosTransactionLine.UNIT_QUANTITY.name());
    BigDecimal stock = draft.decimal(LINES, i, PosTransactionLine.STOCK_QUANTITY.name());
    if (quantity == null || unit == null || stock == null || unit.signum() == 0) {
      return null;
    }
    return quantity.multiply(stock).divide(unit, 4, RoundingMode.HALF_UP);
  }

  // ---- validate ----

  @Override
  public void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    Map<Long, ProductInfo> products = products(uow, rc, draft);
    for (int i = 0; i < draft.size(LINES); i++) {
      String at = LINES + "[" + i + "].";
      BigDecimal quantity = draft.decimal(LINES, i, PosTransactionLine.QUANTITY.name());
      if (quantity != null && quantity.signum() <= 0 && !CartReturns.isAdjustment(draft, i)) { // its: NOTHING_HELD
        v.add(at + PosTransactionLine.QUANTITY.name(), "MUST_BE_POSITIVE", "must be above zero");
      }
      ProductInfo p = product(draft, i, products);
      boolean newlyNamed = !CartReturns.isCredit(draft, i)
          && draft.get(LINES, i, PosTransactionLine.PRODUCT_ID.name()) instanceof Long id
          && !id.equals(draft.stored(LINES, i, PosTransactionLine.PRODUCT_ID.name()));
      if (p == null || !newlyNamed) {
        continue;
      }
      if (!p.isEnabled()) {
        v.add(at + PosTransactionLine.PRODUCT_ID.name(), "PRODUCT_DISABLED", "product " + p.productNo()
            + " is disabled", Validation.params("productNo", p.productNo()));
      } else if (draft.get(LINES, i, PosTransactionLine.UNIT_PRICE.name()) == null) {
        v.add(at + PosTransactionLine.PRODUCT_ID.name(), "NOT_PRICED", "product " + p.productNo()
            + " is priced in another currency", Validation.params("productNo", p.productNo()));
      }
    }
    for (int i = 0; i < draft.size(LINES); i++) {
      ProductInfo p = product(draft, i, products);
      if (p != null && CartReturns.isNoReceipt(draft, i)
          && draft.get(LINES, i, PosTransactionLine.UNIT_PRICE.name()) == null) {
        v.add(LINES + "[" + i + "]." + PosTransactionLine.PRODUCT_ID.name(), "NOT_PRICED", "product "
            + p.productNo() + " is priced in another currency", Validation.params("productNo", p.productNo()));
      }
    }
    checkUnits(uow, rc, draft, products, v);
    discounts.validate(uow, rc, draft, v);
    returns.validate(uow, rc, draft, (draft.get(PosTransaction.CHANGE_ORDER_ID.name()) instanceof Long changed
        ? orderSite(uow, rc, changed) : site(uow, rc, draft)).orElse(null), v);
    String customerField = PosTransaction.CUSTOMER_ID.name();
    if (draft.get(customerField) instanceof Long id && !id.equals(draft.stored(customerField))) {
      customers.customer(uow, rc.companyId(), id).filter(c -> !c.isEnabled()).ifPresent(c -> v.add(customerField,
          "CUSTOMER_DISABLED", "customer " + c.customerNo() + " is disabled",
          Validation.params("customerNo", c.customerNo())));
    }
    checkSalesStaff(uow, rc, draft, v);
    checkAccountPayment(uow, rc, draft, v);
    checkTaxExemption(uow, rc, draft, v);
    checkQuote(uow, rc, draft, v);
    checkOrder(uow, rc, draft, v);
    checkOrderPayment(uow, rc, draft, v);
    checkPickup(uow, rc, draft, v);
    checkChange(uow, rc, draft, v);
  }

  /**
   * A change of a customer order (§33.15 steps 9f1, 9f2), set by POST
   * /pos/carts/{id}/order-change: a cart of its own (accountPayment,
   * depositOrderId, isOrder, isQuote: CHANGE_ALONE), its customer the
   * order's (customerId: ORDER_OTHER_CUSTOMER), no discount of its own
   * (discountPercent, discountAmount: NOT_APPLICABLE). Its lines (step 9f2):
   * sale lines (lines[i].lineKind: NOT_IN_AN_ORDER) of an order still open
   * (lines: CUSTOMER_ORDER_NOT_OPEN), sourced at the site of the order's
   * store (CartReturns). A line replacing one of the order's: a line the
   * cart holds, once (replacesOrderLineId: NOT_A_LINE_OF_THE_CHANGE), its
   * product, unit and quantity the line's (REPLACEMENT_FIXED: cancel it and
   * add another instead). Outside a change, replacesOrderLineId is
   * NOT_APPLICABLE.
   */
  private void checkChange(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    String replacesField = PosTransactionLine.REPLACES_ORDER_LINE_ID.name();
    if (!(draft.get(PosTransaction.CHANGE_ORDER_ID.name()) instanceof Long orderId)) {
      for (int i = 0; i < draft.size(LINES); i++) {
        if (draft.get(LINES, i, replacesField) != null) {
          v.add(LINES + "[" + i + "]." + replacesField, "NOT_APPLICABLE", "only a change of an order replaces "
              + "its lines");
        }
      }
      return;
    }
    for (String f : List.of(PosTransaction.DISCOUNT_PERCENT.name(), PosTransaction.DISCOUNT_AMOUNT.name())) {
      Object value = draft.get(f);
      if (value != null && !(value instanceof BigDecimal d && d.signum() == 0)) {
        v.add(f, "NOT_APPLICABLE", "a change's lines take their own discounts");
      }
    }
    for (int i = 0; i < draft.size(LINES); i++) {
      if (CartReturns.isCredit(draft, i)) {
        v.add(LINES + "[" + i + "]." + PosTransactionLine.LINE_KIND.name(), "NOT_IN_AN_ORDER",
            "an order holds sale lines only");
      }
    }
    Optional<PosCustomerOrderRepository.OrderToPay> order = findOrder.execute(uow,
        new FindOrderToPayOperation.Input(rc.companyId(), orderId, false));
    if (draft.size(LINES) > 0 && order.isPresent() && !order.get().open()) {
      v.add(LINES, "CUSTOMER_ORDER_NOT_OPEN", "customer order " + order.get().orderNo() + " takes no more lines",
          Validation.params("orderNo", order.get().orderNo()));
    }
    Map<Long, LineToCopy> copies = copies(uow, rc, draft);
    Set<Long> replaced = new java.util.HashSet<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      if (!(draft.get(LINES, i, replacesField) instanceof Long r)) {
        continue;
      }
      String at = LINES + "[" + i + "].";
      LineToCopy copy = copies.get(r);
      if (copy == null || copy.orderId() != orderId || draft.id().isEmpty()
          || !draft.id().get().equals(copy.changeTransactionId()) || !replaced.add(r)) {
        v.add(at + replacesField, "NOT_A_LINE_OF_THE_CHANGE", "is not a line of the order this cart replaces");
        continue;
      }
      if (!Long.valueOf(copy.productId()).equals(draft.get(LINES, i, PosTransactionLine.PRODUCT_ID.name()))) {
        v.add(at + PosTransactionLine.PRODUCT_ID.name(), "REPLACEMENT_FIXED", "a replacing line keeps its product");
      }
      if (!Long.valueOf(copy.unitOfMeasureId()).equals(draft.get(LINES, i,
          PosTransactionLine.UNIT_OF_MEASURE_ID.name()))) {
        v.add(at + PosTransactionLine.UNIT_OF_MEASURE_ID.name(), "REPLACEMENT_FIXED",
            "a replacing line keeps its unit");
      }
      BigDecimal quantity = draft.decimal(LINES, i, PosTransactionLine.QUANTITY.name());
      if (quantity == null || quantity.compareTo(copy.quantity()) != 0) {
        v.add(at + PosTransactionLine.QUANTITY.name(), "REPLACEMENT_FIXED", "a replacing line keeps its quantity: "
            + "cancel the line and add another instead");
      }
    }
    for (String f : List.of(PosTransaction.ACCOUNT_PAYMENT.name(), PosTransaction.DEPOSIT_ORDER_ID.name())) {
      if (draft.get(f) != null) {
        v.add(f, "CHANGE_ALONE", "a change of an order is a cart of its own");
      }
    }
    for (String f : List.of(PosTransaction.IS_ORDER.name(), PosTransaction.IS_QUOTE.name())) {
      if (Boolean.TRUE.equals(draft.get(f))) {
        v.add(f, "CHANGE_ALONE", "a change of an order is a cart of its own");
      }
    }
    order.filter(o -> !Long.valueOf(o.customerId()).equals(draft.get(PosTransaction.CUSTOMER_ID.name())))
        .ifPresent(o -> v.add(PosTransaction.CUSTOMER_ID.name(), "ORDER_OTHER_CUSTOMER", "customer order "
            + o.orderNo() + " is another customer's", Validation.params("orderNo", o.orderNo())));
  }

  /**
   * A pickup (§33.15 step 9e), set by POST /pos/carts/{id}/pickup: a cart of
   * its own (lines, accountPayment, depositOrderId, isOrder, isQuote:
   * PICKUP_ALONE), its customer the order's (customerId:
   * ORDER_OTHER_CUSTOMER).
   */
  private void checkPickup(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    if (!(draft.get(PosTransaction.PICKUP_ORDER_ID.name()) instanceof Long orderId)) {
      return;
    }
    if (draft.size(LINES) > 0) {
      v.add(LINES, "PICKUP_ALONE", "a pickup is a cart of its own: take the order's lines in another cart");
    }
    for (String f : List.of(PosTransaction.ACCOUNT_PAYMENT.name(), PosTransaction.DEPOSIT_ORDER_ID.name())) {
      if (draft.get(f) != null) {
        v.add(f, "PICKUP_ALONE", "a pickup is a cart of its own");
      }
    }
    for (String f : List.of(PosTransaction.IS_ORDER.name(), PosTransaction.IS_QUOTE.name())) {
      if (Boolean.TRUE.equals(draft.get(f))) {
        v.add(f, "PICKUP_ALONE", "a pickup is a cart of its own");
      }
    }
    findOrder.execute(uow, new FindOrderToPayOperation.Input(rc.companyId(), orderId, false))
        .filter(o -> !Long.valueOf(o.customerId()).equals(draft.get(PosTransaction.CUSTOMER_ID.name())))
        .ifPresent(o -> v.add(PosTransaction.CUSTOMER_ID.name(), "ORDER_OTHER_CUSTOMER", "customer order "
            + o.orderNo() + " is another customer's", Validation.params("orderNo", o.orderNo())));
  }

  /**
   * A deposit on an existing customer order (§33.15 step 9d2): the order
   * (depositOrderId: NOT_FOUND) still open, or partly fulfilled (CUSTOMER_ORDER_NOT_OPEN), its customer the
   * cart's (customerId: ORDER_OTHER_CUSTOMER); orderPayment above zero
   * (MUST_BE_POSITIVE) and no more than what is left to pay on it
   * (DEPOSIT_EXCEEDS_BALANCE, param balance), each given with the other
   * (REQUIRED); a cart of its own (ORDER_PAYMENT_ALONE: lines, a payment on
   * account, an order or a quote).
   */
  private void checkOrderPayment(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    String orderField = PosTransaction.DEPOSIT_ORDER_ID.name();
    String amountField = PosTransaction.ORDER_PAYMENT.name();
    Object orderId = draft.get(orderField);
    BigDecimal amount = draft.decimal(amountField);
    if (orderId == null && amount == null) {
      return;
    }
    if (orderId == null) {
      v.add(orderField, "REQUIRED", "is required: the order the deposit is on");
    }
    if (amount == null) {
      v.add(amountField, "REQUIRED", "is required: the deposit's amount");
    } else if (amount.signum() <= 0) {
      v.add(amountField, "MUST_BE_POSITIVE", "must be above zero");
    }
    if (draft.size(LINES) > 0 || draft.decimal(PosTransaction.ACCOUNT_PAYMENT.name()) != null
        || Boolean.TRUE.equals(draft.get(PosTransaction.IS_ORDER.name()))
        || Boolean.TRUE.equals(draft.get(PosTransaction.IS_QUOTE.name()))) {
      v.add(amountField, "ORDER_PAYMENT_ALONE", "a deposit on an order is a cart of its own, without lines");
    }
    if (!(orderId instanceof Long id)) {
      return;
    }
    PosCustomerOrderRepository.OrderToPay order = findOrder.execute(uow,
        new FindOrderToPayOperation.Input(rc.companyId(), id, false)).orElse(null);
    if (order == null) {
      v.add(orderField, "NOT_FOUND", "no customer order " + id);
      return;
    }
    if (!order.open()) {
      v.add(orderField, "CUSTOMER_ORDER_NOT_OPEN", "customer order " + order.orderNo() + " takes no more deposits",
          Validation.params("orderNo", order.orderNo()));
    }
    if (!Long.valueOf(order.customerId()).equals(draft.get(PosTransaction.CUSTOMER_ID.name()))) {
      v.add(PosTransaction.CUSTOMER_ID.name(), "ORDER_OTHER_CUSTOMER", "customer order " + order.orderNo()
          + " is another customer's", Validation.params("orderNo", order.orderNo()));
    }
    if (amount != null && amount.compareTo(order.balance()) > 0) {
      v.add(amountField, "DEPOSIT_EXCEEDS_BALANCE", "is more than the " + order.balance().toPlainString()
          + " left to pay on customer order " + order.orderNo(),
          Validation.params("balance", order.balance(), "orderNo", order.orderNo()));
    }
  }

  /**
   * An order (§33.15 step 9d1): not a quote too (isOrder: NOT_WITH_A_QUOTE);
   * a customer's, other than the store's walk-in (customerId:
   * ORDER_CUSTOMER_REQUIRED); of sale lines only (lines[i].lineKind,
   * accountPayment: NOT_IN_AN_ORDER); a delivery with its address
   * (deliveryAddressLine1, deliveryCity, deliveryProvinceCode,
   * deliveryPostalCode: REQUIRED). What only an order takes, given to a sale:
   * NOT_APPLICABLE.
   */
  private void checkOrder(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    if (!Boolean.TRUE.equals(draft.get(PosTransaction.IS_ORDER.name()))) {
      for (String f : ORDER_FIELDS) {
        if (draft.get(f) != null) {
          v.add(f, "NOT_APPLICABLE", "only an order takes it");
        }
      }
      return;
    }
    if (Boolean.TRUE.equals(draft.get(PosTransaction.IS_QUOTE.name()))) {
      v.add(PosTransaction.IS_ORDER.name(), "NOT_WITH_A_QUOTE", "a cart is a quote or an order, not both");
    }
    Object customer = draft.get(PosTransaction.CUSTOMER_ID.name());
    Long walkIn = draft.get(PosTransaction.STORE_ID.name()) instanceof Long storeId
        ? findStore.execute(uow, new FindCartStoreOperation.Input(rc.companyId(), storeId))
            .map(PosCartRepository.CartStore::walkInCustomerId).orElse(null)
        : null;
    if (!(customer instanceof Long id) || id.equals(walkIn)) {
      v.add(PosTransaction.CUSTOMER_ID.name(), "ORDER_CUSTOMER_REQUIRED", "an order is a customer's: choose them "
          + "first");
    }
    if (draft.decimal(PosTransaction.ACCOUNT_PAYMENT.name()) != null) {
      v.add(PosTransaction.ACCOUNT_PAYMENT.name(), "NOT_IN_AN_ORDER", "an order holds sale lines only");
    }
    for (int i = 0; i < draft.size(LINES); i++) {
      if (CartReturns.isCredit(draft, i)) {
        v.add(LINES + "[" + i + "]." + PosTransactionLine.LINE_KIND.name(), "NOT_IN_AN_ORDER",
            "an order holds sale lines only");
      }
    }
    if (isDelivery(draft)) {
      for (Field<PosTransaction, String> f : List.of(PosTransaction.DELIVERY_ADDRESS_LINE1,
          PosTransaction.DELIVERY_CITY, PosTransaction.DELIVERY_PROVINCE_CODE, PosTransaction.DELIVERY_POSTAL_CODE)) {
        if (!hasText(draft.get(f.name()))) {
          v.add(f.name(), "REQUIRED", "is required to deliver");
        }
      }
    }
  }

  /**
   * A quote (§33.15 step 9c): a customer's, other than the store's walk-in
   * (customerId: QUOTE_CUSTOMER_REQUIRED), of sale lines only (a return or a
   * price adjustment, lines[i].lineKind; a payment on account,
   * accountPayment: NOT_IN_A_QUOTE).
   */
  private void checkQuote(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    if (!Boolean.TRUE.equals(draft.get(PosTransaction.IS_QUOTE.name()))) {
      return;
    }
    Object customer = draft.get(PosTransaction.CUSTOMER_ID.name());
    Long walkIn = draft.get(PosTransaction.STORE_ID.name()) instanceof Long storeId
        ? findStore.execute(uow, new FindCartStoreOperation.Input(rc.companyId(), storeId))
            .map(PosCartRepository.CartStore::walkInCustomerId).orElse(null)
        : null;
    if (!(customer instanceof Long id) || id.equals(walkIn)) {
      v.add(PosTransaction.CUSTOMER_ID.name(), "QUOTE_CUSTOMER_REQUIRED", "a quote is a customer's: choose them "
          + "first");
    }
    if (draft.decimal(PosTransaction.ACCOUNT_PAYMENT.name()) != null) {
      v.add(PosTransaction.ACCOUNT_PAYMENT.name(), "NOT_IN_A_QUOTE", "a quote holds sale lines only");
    }
    for (int i = 0; i < draft.size(LINES); i++) {
      if (CartReturns.isCredit(draft, i)) {
        v.add(LINES + "[" + i + "]." + PosTransactionLine.LINE_KIND.name(), "NOT_IN_A_QUOTE",
            "a quote holds sale lines only");
      }
    }
  }

  /**
   * The cart's tax exemption (§19.7): a type that exists, enabled when newly
   * chosen (TAX_EXEMPTION_DISABLED), with its number when the type requires
   * one (REQUIRED); without a customer, or for the walk-in, whose it is
   * (taxExemptionHolder: REQUIRED), so the transaction keeps what a tax audit
   * asks. A number or holder needs a type. None on a payment on account.
   */
  private void checkTaxExemption(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    String field = PosTransaction.TAX_EXEMPTION_CODE.name();
    String numberField = PosTransaction.TAX_EXEMPTION_NUMBER.name();
    String holderField = PosTransaction.TAX_EXEMPTION_HOLDER.name();
    if (!(draft.get(field) instanceof String code)) {
      if (hasText(draft.get(numberField)) || hasText(draft.get(holderField))) {
        v.add(field, "REQUIRED", "a tax exemption's number or holder needs its type");
      }
      return;
    }
    if (draft.decimal(PosTransaction.ACCOUNT_PAYMENT.name()) != null) {
      v.add(field, "NO_TAX_TO_EXEMPT", "a payment on account has no taxes to exempt");
      return;
    }
    Optional<TaxApi.Exemption> found = taxes.exemption(uow, rc.companyId(), code);
    if (found.isEmpty()) {
      v.add(field, "UNKNOWN_TAX_EXEMPTION", "no tax exemption type " + code, Validation.params("code", code));
      return;
    }
    if (!found.get().enabled() && !code.equals(draft.stored(field))) {
      v.add(field, "TAX_EXEMPTION_DISABLED", "tax exemption " + code + " is disabled",
          Validation.params("code", code));
    }
    if (found.get().numberRequired() && !hasText(draft.get(numberField))) {
      v.add(numberField, "REQUIRED", "tax exemption " + code + " needs its certificate number");
    }
    Object customer = draft.get(PosTransaction.CUSTOMER_ID.name());
    Long walkIn = draft.get(PosTransaction.STORE_ID.name()) instanceof Long storeId
        ? findStore.execute(uow, new FindCartStoreOperation.Input(rc.companyId(), storeId))
            .map(PosCartRepository.CartStore::walkInCustomerId).orElse(null)
        : null;
    if ((!(customer instanceof Long id) || id.equals(walkIn)) && !hasText(draft.get(holderField))) {
      v.add(holderField, "REQUIRED", "a walk-in's tax exemption needs whose certificate it is");
    }
  }

  /**
   * A payment on account (§33.15 step 7d): above zero (MUST_BE_POSITIVE), a
   * cart of its own (ACCOUNT_PAYMENT_ALONE with lines), to a customer other
   * than the walk-in (customerId: CUSTOMER_REQUIRED).
   */
  private void checkAccountPayment(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    String field = PosTransaction.ACCOUNT_PAYMENT.name();
    BigDecimal amount = draft.decimal(field);
    if (amount == null) {
      return;
    }
    if (amount.signum() <= 0) {
      v.add(field, "MUST_BE_POSITIVE", "must be above zero");
    }
    if (draft.size(LINES) > 0) {
      v.add(field, "ACCOUNT_PAYMENT_ALONE", "a payment on account is a cart of its own, without lines");
    }
    Object customer = draft.get(PosTransaction.CUSTOMER_ID.name());
    Long walkIn = draft.get(PosTransaction.STORE_ID.name()) instanceof Long storeId
        ? findStore.execute(uow, new FindCartStoreOperation.Input(rc.companyId(), storeId))
            .map(PosCartRepository.CartStore::walkInCustomerId).orElse(null)
        : null;
    if (!(customer instanceof Long id) || id.equals(walkIn)) {
      v.add(PosTransaction.CUSTOMER_ID.name(), "CUSTOMER_REQUIRED", "a payment on account is a customer's: "
          + "choose them first");
    }
  }

  /**
   * A unit newly chosen on a SALE line or a return without a receipt: one of
   * the product's (NOT_A_PRODUCT_UNIT), sellable (NOT_SELLABLE), enabled
   * (UNIT_DISABLED); a line already saved in it may stay in it. A quantity
   * newly given, or in a unit newly chosen, has no more decimals than the
   * unit allows (TOO_MANY_DECIMALS), on every kind of line but a
   * PRICE_ADJUSTMENT (its quantity is the server's).
   */
  private void checkUnits(UnitOfWork uow, RequestContext rc, Draft draft, Map<Long, ProductInfo> products,
      Validation v) {
    Map<Long, ProductUnits> units = products.isEmpty() ? Map.of()
        : items.units(uow, rc.companyId(), products.keySet());
    String unitField = PosTransactionLine.UNIT_OF_MEASURE_ID.name();
    String quantityField = PosTransactionLine.QUANTITY.name();
    for (int i = 0; i < draft.size(LINES); i++) {
      ProductInfo p = product(draft, i, products);
      if (p == null) {
        continue;
      }
      ProductUnits u = units.get(p.id());
      if (u == null || !(draft.get(LINES, i, unitField) instanceof Long unitId)
          || CartReturns.isAdjustment(draft, i)) {
        continue;
      }
      String at = LINES + "[" + i + "].";
      boolean newUnit = !unitId.equals(draft.stored(LINES, i, unitField));
      Optional<UnitInfo> unit = u.unit(unitId);
      if (newUnit && (!CartReturns.isCredit(draft, i) || CartReturns.isNoReceipt(draft, i))) {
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

  /** A sales staff member newly named, on the cart or a line, is enabled; one already saved may stay. */
  private void checkSalesStaff(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    Map<String, Long> named = new LinkedHashMap<>();
    String field = PosTransaction.SALES_STAFF_ID.name();
    if (draft.get(field) instanceof Long id && !id.equals(draft.stored(field))) {
      named.put(field, id);
    }
    String lineField = PosTransactionLine.SALES_STAFF_ID.name();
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

  // ---- lookups ----

  private Optional<SiteInfo> site(UnitOfWork uow, RequestContext rc, Draft draft) {
    if (!(draft.get(PosTransaction.STORE_ID.name()) instanceof Long storeId)) {
      return Optional.empty();
    }
    Optional<CartStore> store = findStore.execute(uow, new FindCartStoreOperation.Input(rc.companyId(), storeId));
    return store.map(s -> inventory.sites(uow, rc.companyId(), List.of(s.siteId())).get(s.siteId()));
  }

  private static ProductInfo product(Draft draft, int i, Map<Long, ProductInfo> products) {
    return draft.get(LINES, i, PosTransactionLine.PRODUCT_ID.name()) instanceof Long id ? products.get(id) : null;
  }

  private Map<Long, ProductInfo> products(UnitOfWork uow, RequestContext rc, Draft draft) {
    Set<Long> ids = new LinkedHashSet<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      if (draft.get(LINES, i, PosTransactionLine.PRODUCT_ID.name()) instanceof Long id) {
        ids.add(id);
      }
    }
    return ids.isEmpty() ? Map.of() : items.products(uow, rc.companyId(), ids);
  }
}
