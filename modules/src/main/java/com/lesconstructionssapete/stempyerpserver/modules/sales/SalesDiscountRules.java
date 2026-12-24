package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Limits;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Reason;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.shared.Discounts;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * The rules of discounts and price overrides on a sales invoice
 * (docs/ARCHITECTURE.md §32.5, §32.7), run by SalesInvoiceService.validate
 * once calculate has computed the amounts.
 *
 * <p>
 * Reasons: a discount (line or invoice) needs a discount reason code, a unit
 * price other than the list price a price override one, each an enabled
 * code of that kind. A percentage or an amount, not both; no more off than
 * there is.
 *
 * <p>
 * Limits (invoices only: a credit note gives back what was charged): what a
 * line or the invoice asks for (a line discount, a price below or above the
 * list price, a discounted or overridden price below the product's cost, an
 * invoice discount, Limits.Kind) is checked against the limits of whoever
 * saves. What is above them is refused with OVER_LIMIT on its field: someone
 * whose role allows it must save the invoice (there is no approval in the
 * back office; the POS will bring its own). What was saved passed the limits
 * of whoever saved it, so it stays while it doesn't grow: the same product at
 * a unit price no lower and a discount no larger (in percent); the invoice's
 * discount no larger in percent of the lines. Anything that grows is checked
 * again.
 */
final class SalesDiscountRules {

  private static final String LINES = SalesInvoiceService.LINES;

  /** What one line (index) or the invoice (-1) asks for beyond the list price; the discount it is, if one. */
  private record Ask(Limits.Kind kind, BigDecimal value, String path, Discounts.Taken discount) {

    Ask(Limits.Kind kind, BigDecimal value, String path) {
      this(kind, value, path, null);
    }

    static Ask of(Limits.Kind kind, Discounts.Taken discount, String path) {
      return new Ask(kind, discount.percent(), path, discount);
    }

    boolean coveredBy(Limits limits) {
      return limits.covers(kind, value) || discount != null && discount.within(limits.limit(kind));
    }
  }

  private record Subject(int line, List<Ask> asks) {
    boolean header() {
      return line < 0;
    }
  }

  private final PricingApi pricing;
  private final CompanyApi company;

  SalesDiscountRules(PricingApi pricing, CompanyApi company) {
    this.pricing = pricing;
    this.company = company;
  }

  void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v, Map<Long, ProductInfo> products,
      boolean creditNote) {
    checkReasons(uow, rc, draft, v);
    if (!creditNote && draft.currency(SalesInvoice.TOTAL.name()).isPresent()) {
      checkLimits(uow, rc, draft, v, products);
    }
  }

  // ---- reasons and shapes ----

  private void checkReasons(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    Set<String> codes = new LinkedHashSet<>();
    addCode(codes, draft.get(SalesInvoice.DISCOUNT_REASON_CODE.name()));
    for (int i = 0; i < draft.size(LINES); i++) {
      addCode(codes, draft.get(LINES, i, SalesInvoiceLine.DISCOUNT_REASON_CODE.name()));
      addCode(codes, draft.get(LINES, i, SalesInvoiceLine.PRICE_OVERRIDE_REASON_CODE.name()));
    }
    Map<String, Reason> reasons = codes.isEmpty() ? Map.of() : pricing.reasons(uow, rc.companyId(), codes);

    for (int i = 0; i < draft.size(LINES); i++) {
      String at = LINES + "[" + i + "].";
      BigDecimal percent = draft.decimal(LINES, i, SalesInvoiceLine.DISCOUNT_PERCENT.name());
      BigDecimal amount = draft.decimal(LINES, i, SalesInvoiceLine.DISCOUNT_AMOUNT.name());
      Money gross = SalesInvoiceService.gross(draft, i);
      checkDiscount(v, at, percent, amount, gross, SalesInvoiceLine.DISCOUNT_PERCENT.name(),
          SalesInvoiceLine.DISCOUNT_AMOUNT.name());
      if (positive(percent) || positive(amount)) {
        checkReason(v, at + SalesInvoiceLine.DISCOUNT_REASON_CODE.name(),
            draft.get(LINES, i, SalesInvoiceLine.DISCOUNT_REASON_CODE.name()), ReasonKind.DISCOUNT, reasons,
            "is required with a discount");
      }
      if (overridden(draft, i)) {
        checkReason(v, at + SalesInvoiceLine.PRICE_OVERRIDE_REASON_CODE.name(),
            draft.get(LINES, i, SalesInvoiceLine.PRICE_OVERRIDE_REASON_CODE.name()), ReasonKind.PRICE_OVERRIDE,
            reasons, "is required with a price other than the list price");
      }
    }
    BigDecimal percent = draft.decimal(SalesInvoice.DISCOUNT_PERCENT.name());
    BigDecimal amount = draft.decimal(SalesInvoice.DISCOUNT_AMOUNT.name());
    Optional<java.util.Currency> currency = draft.currency(SalesInvoice.TOTAL.name());
    Money base = currency.map(c -> Discounts.positiveTotal(Money.zero(c), afterLineDiscounts(draft, c)))
        .orElse(null);
    checkDiscount(v, "", percent, amount, base, SalesInvoice.DISCOUNT_PERCENT.name(),
        SalesInvoice.DISCOUNT_AMOUNT.name());
    if (positive(percent) || positive(amount)) {
      checkReason(v, SalesInvoice.DISCOUNT_REASON_CODE.name(), draft.get(SalesInvoice.DISCOUNT_REASON_CODE.name()),
          ReasonKind.DISCOUNT, reasons, "is required with a discount");
    }
  }

  /** One or the other, on something to take it off, no more than it. */
  private static void checkDiscount(Validation v, String at, BigDecimal percent, BigDecimal amount, Money base,
      String percentField, String amountField) {
    if (percent != null && amount != null) {
      v.add(at + amountField, "DISCOUNT_PERCENT_AND_AMOUNT", "give a percentage or an amount, not both");
      return;
    }
    if (!(positive(percent) || positive(amount)) || base == null) {
      return;
    }
    String path = at + (positive(percent) ? percentField : amountField);
    if (!base.isPositive()) {
      v.add(path, "NOTHING_TO_DISCOUNT", "there is no positive amount to take a discount off");
    } else if (positive(amount) && amount.compareTo(base.amount()) > 0) {
      v.add(path, "DISCOUNT_EXCEEDS_AMOUNT", "is more than the " + base.amount().toPlainString() + " it is taken off",
          Validation.params("amount", base));
    }
  }

  private static void checkReason(Validation v, String path, Object code, ReasonKind kind,
      Map<String, Reason> reasons, String requiredMessage) {
    if (!(code instanceof String c) || c.isBlank()) {
      v.add(path, "REQUIRED", requiredMessage);
      return;
    }
    Reason reason = reasons.get(c);
    if (reason == null || !reason.isEnabled() || reason.kind() != kind) {
      v.add(path, "UNKNOWN_REASON_CODE", "no enabled " + kind + " reason code " + c,
          Validation.params("code", c, "kind", kind.name()));
    }
  }

  // ---- limits ----

  private void checkLimits(UnitOfWork uow, RequestContext rc, Draft draft, Validation v,
      Map<Long, ProductInfo> products) {
    java.util.Currency currency = draft.currency(SalesInvoice.TOTAL.name()).orElseThrow();
    List<Subject> subjects = asks(uow, rc, draft, products, currency);
    if (subjects.stream().allMatch(s -> s.asks().isEmpty())) {
      return;
    }
    Limits mine = pricing.limits(uow, rc.companyId(), rc.userId());
    for (Subject s : subjects) {
      if (s.asks().isEmpty() || kept(draft, s, currency)) {
        continue; // nothing asked, or no more than when it was saved
      }
      for (Ask ask : s.asks()) {
        if (!ask.coveredBy(mine)) {
          v.add(ask.path(), "OVER_LIMIT", "is above your limit: someone whose role allows it must save it",
              params(ask, mine));
        }
      }
    }
  }

  /** What each line, then the invoice, asks for beyond what anyone may do. */
  private List<Subject> asks(UnitOfWork uow, RequestContext rc, Draft draft, Map<Long, ProductInfo> products,
      java.util.Currency currency) {
    List<Subject> out = new ArrayList<>();
    List<Money> afterLine = afterLineDiscounts(draft, currency);
    Optional<Long> base = Optional.empty();
    boolean baseRead = false;
    for (int i = 0; i < draft.size(LINES); i++) {
      List<Ask> asks = new ArrayList<>();
      String at = LINES + "[" + i + "].";
      Money gross = SalesInvoiceService.gross(draft, i);
      boolean discounted = gross != null && gross.isPositive() && afterLine.get(i) != null
          && afterLine.get(i).isLessThan(gross);
      if (discounted) {
        asks.add(Ask.of(Limits.Kind.LINE_DISCOUNT, new Discounts.Taken(gross.minus(afterLine.get(i)), gross,
            draft.decimal(LINES, i, SalesInvoiceLine.DISCOUNT_PERCENT.name())),
            at + (draft.decimal(LINES, i, SalesInvoiceLine.DISCOUNT_PERCENT.name()) != null
                ? SalesInvoiceLine.DISCOUNT_PERCENT.name()
                : SalesInvoiceLine.DISCOUNT_AMOUNT.name())));
      }
      boolean overridden = overridden(draft, i);
      if (overridden) {
        asks.add(new Ask(Limits.Kind.PRICE_OVERRIDE, belowList(draft, i),
            at + SalesInvoiceLine.UNIT_PRICE.name()));
      }
      ProductInfo p = draft.get(LINES, i, SalesInvoiceLine.PRODUCT_ID.name()) instanceof Long id ? products.get(id)
          : null;
      BigDecimal quantity = draft.decimal(LINES, i, SalesInvoiceLine.QUANTITY.name());
      if ((discounted || overridden) && p != null && p.unitCost() != null && p.unitCost().signum() > 0
          && quantity != null && quantity.signum() > 0 && afterLine.get(i) != null) {
        if (!baseRead) {
          base = company.baseCurrencyId(uow, rc.companyId());
          baseRead = true;
        }
        BigDecimal netUnit = afterLine.get(i).amount().divide(quantity, 4, RoundingMode.HALF_UP);
        if (base.isPresent() && base.get().equals(draft.get(SalesInvoice.CURRENCY_ID.name()))
            && netUnit.compareTo(p.unitCost()) < 0) {
          asks.add(new Ask(Limits.Kind.BELOW_COST, netUnit, at + SalesInvoiceLine.UNIT_PRICE.name()));
        }
      }
      out.add(new Subject(i, asks));
    }
    List<Ask> header = new ArrayList<>();
    Discounts.Taken order = new Discounts.Taken(
        money(draft.decimal(SalesInvoice.ORDER_DISCOUNT_TOTAL.name()), currency),
        Discounts.positiveTotal(Money.zero(currency), afterLine),
        draft.decimal(SalesInvoice.DISCOUNT_PERCENT.name()));
    if (order.off().isPositive()) {
      header.add(Ask.of(Limits.Kind.DOCUMENT_DISCOUNT, order,
          draft.decimal(SalesInvoice.DISCOUNT_PERCENT.name()) != null ? SalesInvoice.DISCOUNT_PERCENT.name()
              : SalesInvoice.DISCOUNT_AMOUNT.name()));
    }
    out.add(new Subject(-1, header));
    return out;
  }

  /** Whether this line or the invoice asks for no more than when it was saved. */
  private static boolean kept(Draft draft, Subject s, java.util.Currency currency) {
    if (s.header()) {
      if (draft.id().isEmpty()) {
        return false;
      }
      Money off = money(decimal(draft.stored(SalesInvoice.ORDER_DISCOUNT_TOTAL.name())), currency);
      // the lines before it: the subtotal is after it
      Discounts.Taken before = new Discounts.Taken(off,
          money(decimal(draft.stored(SalesInvoice.SUBTOTAL.name())), currency).plus(off),
          decimal(draft.stored(SalesInvoice.DISCOUNT_PERCENT.name())));
      return s.asks().stream().allMatch(a -> a.discount().noMoreThan(before));
    }
    int i = s.line();
    if (draft.stored(LINES, i, SalesInvoiceLine.PRODUCT_ID.name()) == null
        || !Objects.equals(draft.stored(LINES, i, SalesInvoiceLine.PRODUCT_ID.name()),
            draft.get(LINES, i, SalesInvoiceLine.PRODUCT_ID.name()))) {
      return false;
    }
    BigDecimal price = draft.decimal(LINES, i, SalesInvoiceLine.UNIT_PRICE.name());
    BigDecimal storedPrice = decimal(draft.stored(LINES, i, SalesInvoiceLine.UNIT_PRICE.name()));
    BigDecimal storedQuantity = decimal(draft.stored(LINES, i, SalesInvoiceLine.QUANTITY.name()));
    if (price == null || storedPrice == null || storedQuantity == null || price.compareTo(storedPrice) < 0) {
      return false;
    }
    Money storedGross = Money.of(storedPrice, currency).times(storedQuantity).rounded();
    Money storedOff = Discounts.discount(storedGross,
        decimal(draft.stored(LINES, i, SalesInvoiceLine.DISCOUNT_PERCENT.name())),
        decimal(draft.stored(LINES, i, SalesInvoiceLine.DISCOUNT_AMOUNT.name())));
    Discounts.Taken before = new Discounts.Taken(storedOff, storedGross,
        decimal(draft.stored(LINES, i, SalesInvoiceLine.DISCOUNT_PERCENT.name())));
    return s.asks().stream().filter(a -> a.kind() == Limits.Kind.LINE_DISCOUNT)
        .allMatch(a -> a.discount().noMoreThan(before));
  }

  private static Map<String, Object> params(Ask ask, Limits mine) {
    Map<String, Object> params = new LinkedHashMap<>();
    params.put("what", ask.kind().name());
    if (ask.kind() != Limits.Kind.BELOW_COST) {
      params.put("value", ask.value().setScale(2, RoundingMode.HALF_UP));
      BigDecimal limit = mine.limit(ask.kind());
      if (limit != null) {
        params.put("limit", limit.setScale(2, RoundingMode.HALF_UP));
      }
    }
    return params;
  }

  // ---- amounts ----

  /** Each line's quantity x price less its own discount, as calculate left it (null while incomplete). */
  private static List<Money> afterLineDiscounts(Draft draft, java.util.Currency currency) {
    List<Money> out = new ArrayList<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      BigDecimal amount = draft.decimal(LINES, i, SalesInvoiceLine.LINE_AMOUNT.name());
      BigDecimal share = draft.decimal(LINES, i, SalesInvoiceLine.ORDER_DISCOUNT_AMOUNT.name());
      out.add(SalesInvoiceService.gross(draft, i) == null || amount == null ? null
          : Money.of(amount.add(share == null ? BigDecimal.ZERO : share), currency));
    }
    return out;
  }

  private static Money money(BigDecimal amount, java.util.Currency currency) {
    return amount == null ? Money.zero(currency) : Money.of(amount, currency);
  }

  /** A unit price other than a known list price. */
  static boolean overridden(Draft draft, int i) {
    BigDecimal list = draft.decimal(LINES, i, SalesInvoiceLine.LIST_PRICE.name());
    BigDecimal price = draft.decimal(LINES, i, SalesInvoiceLine.UNIT_PRICE.name());
    return list != null && price != null && list.compareTo(price) != 0;
  }

  /** How far below the list price the unit price is, in percent (negative: above it). */
  private static BigDecimal belowList(Draft draft, int i) {
    BigDecimal list = draft.decimal(LINES, i, SalesInvoiceLine.LIST_PRICE.name());
    BigDecimal price = draft.decimal(LINES, i, SalesInvoiceLine.UNIT_PRICE.name());
    if (list.signum() <= 0) {
      return price.compareTo(list) < 0 ? BigDecimal.valueOf(100) : BigDecimal.valueOf(-1);
    }
    return list.subtract(price).multiply(BigDecimal.valueOf(100)).divide(list, 4, RoundingMode.HALF_UP);
  }

  private static boolean positive(BigDecimal d) {
    return d != null && d.signum() > 0;
  }

  private static BigDecimal decimal(Object o) {
    return o instanceof BigDecimal d ? d : null;
  }

  private static void addCode(Set<String> codes, Object code) {
    if (code instanceof String c && !c.isBlank()) {
      codes.add(c);
    }
  }
}
