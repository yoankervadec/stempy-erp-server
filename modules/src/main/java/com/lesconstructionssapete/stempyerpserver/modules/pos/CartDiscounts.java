package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Currency;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Reason;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.shared.Discounts;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * The shape of the cart's discounts and price overrides (docs/ARCHITECTURE.md
 * §32.5, §33.15 step 4f), run by CartCalculationService.validate once
 * calculate has computed the amounts; the same rules as a sales invoice's.
 * A discount (line or cart) is a percentage or an amount, not both
 * (DISCOUNT_PERCENT_AND_AMOUNT), on something to take it off
 * (NOTHING_TO_DISCOUNT), no more than it (DISCOUNT_EXCEEDS_AMOUNT, param
 * amount), and needs an enabled DISCOUNT reason code; a unit price other
 * than the list price needs an enabled PRICE_OVERRIDE one (REQUIRED,
 * UNKNOWN_REASON_CODE with code and kind). A past price (§33.10, step 5c)
 * is of a date before today (DATE_IN_FUTURE) and needs an enabled
 * PAST_PRICE reason code; it is the line's list price, not an override. The
 * limits are CartLimits'.
 */
final class CartDiscounts {

  private static final String LINES = CartCalculationService.LINES;

  private final PricingApi pricing;

  CartDiscounts(PricingApi pricing) {
    this.pricing = pricing;
  }

  /** A line's quantity x unit price, rounded: what its discount is taken off; null while incomplete. */
  static Money gross(Draft draft, int i) {
    BigDecimal quantity = draft.decimal(LINES, i, PosTransactionLine.QUANTITY.name());
    Money price = draft.money(LINES, i, PosTransactionLine.UNIT_PRICE.name());
    return quantity == null || price == null ? null : price.times(quantity).rounded();
  }

  /** A unit price other than a known list price. */
  static boolean overridden(Draft draft, int i) {
    BigDecimal list = draft.decimal(LINES, i, PosTransactionLine.LIST_PRICE.name());
    BigDecimal price = draft.decimal(LINES, i, PosTransactionLine.UNIT_PRICE.name());
    return list != null && price != null && list.compareTo(price) != 0;
  }

  void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    Set<String> codes = new LinkedHashSet<>();
    addCode(codes, draft.get(PosTransaction.DISCOUNT_REASON_CODE.name()));
    for (int i = 0; i < draft.size(LINES); i++) {
      addCode(codes, draft.get(LINES, i, PosTransactionLine.DISCOUNT_REASON_CODE.name()));
      addCode(codes, draft.get(LINES, i, PosTransactionLine.PRICE_OVERRIDE_REASON_CODE.name()));
      addCode(codes, draft.get(LINES, i, PosTransactionLine.PRICE_DATE_REASON_CODE.name()));
    }
    Map<String, Reason> reasons = codes.isEmpty() ? Map.of() : pricing.reasons(uow, rc.companyId(), codes);

    List<Money> afterLine = new ArrayList<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      String at = LINES + "[" + i + "].";
      BigDecimal percent = draft.decimal(LINES, i, PosTransactionLine.DISCOUNT_PERCENT.name());
      BigDecimal amount = draft.decimal(LINES, i, PosTransactionLine.DISCOUNT_AMOUNT.name());
      Money gross = gross(draft, i);
      checkDiscount(v, at, percent, amount, gross, PosTransactionLine.DISCOUNT_PERCENT.name(),
          PosTransactionLine.DISCOUNT_AMOUNT.name());
      if (positive(percent) || positive(amount)) {
        checkReason(v, at + PosTransactionLine.DISCOUNT_REASON_CODE.name(),
            draft.get(LINES, i, PosTransactionLine.DISCOUNT_REASON_CODE.name()), ReasonKind.DISCOUNT, reasons,
            "is required with a discount");
      }
      if (overridden(draft, i)) {
        checkReason(v, at + PosTransactionLine.PRICE_OVERRIDE_REASON_CODE.name(),
            draft.get(LINES, i, PosTransactionLine.PRICE_OVERRIDE_REASON_CODE.name()), ReasonKind.PRICE_OVERRIDE,
            reasons, "is required with a price other than the list price");
      }
      if (!CartReturns.isCredit(draft, i)
          && draft.get(LINES, i, PosTransactionLine.PRICE_DATE.name()) instanceof LocalDate date) {
        if (!date.isBefore(rc.today())) {
          v.add(at + PosTransactionLine.PRICE_DATE.name(), "DATE_IN_FUTURE", "a past price is of a day before today",
              Validation.params("today", rc.today()));
        }
        checkReason(v, at + PosTransactionLine.PRICE_DATE_REASON_CODE.name(),
            draft.get(LINES, i, PosTransactionLine.PRICE_DATE_REASON_CODE.name()), ReasonKind.PAST_PRICE, reasons,
            "is required with a past price");
      } else if (hasText(draft.get(LINES, i, PosTransactionLine.PRICE_DATE_REASON_CODE.name()))) {
        v.add(at + PosTransactionLine.PRICE_DATE_REASON_CODE.name(), "NOT_APPLICABLE",
            "only with a past price (priceDate)");
      }
      BigDecimal lineAmount = draft.decimal(LINES, i, PosTransactionLine.LINE_AMOUNT.name());
      BigDecimal share = draft.decimal(LINES, i, PosTransactionLine.ORDER_DISCOUNT_AMOUNT.name());
      afterLine.add(gross == null || lineAmount == null ? null
          : Money.of(lineAmount.add(share == null ? BigDecimal.ZERO : share), gross.currency()));
    }
    boolean sales = false;
    for (int i = 0; i < draft.size(LINES); i++) {
      sales |= !CartReturns.isCredit(draft, i);
    }
    if (!sales && draft.size(LINES) > 0) {
      return; // a cart of returns takes no discount: CartReturns says so (NOT_APPLICABLE)
    }
    BigDecimal percent = draft.decimal(PosTransaction.DISCOUNT_PERCENT.name());
    BigDecimal amount = draft.decimal(PosTransaction.DISCOUNT_AMOUNT.name());
    Optional<Currency> currency = draft.currency(PosTransaction.TOTAL.name());
    Money base = currency.map(c -> Discounts.positiveTotal(Money.zero(c), afterLine)).orElse(null);
    checkDiscount(v, "", percent, amount, base, PosTransaction.DISCOUNT_PERCENT.name(),
        PosTransaction.DISCOUNT_AMOUNT.name());
    if (positive(percent) || positive(amount)) {
      checkReason(v, PosTransaction.DISCOUNT_REASON_CODE.name(), draft.get(PosTransaction.DISCOUNT_REASON_CODE
          .name()), ReasonKind.DISCOUNT, reasons, "is required with a discount");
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
      v.add(path, "DISCOUNT_EXCEEDS_AMOUNT", "is more than the " + base.amount().toPlainString()
          + " it is taken off", Validation.params("amount", base));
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

  private static boolean positive(BigDecimal d) {
    return d != null && d.signum() > 0;
  }

  private static boolean hasText(Object value) {
    return value instanceof String s && !s.isBlank();
  }

  private static void addCode(Set<String> codes, Object code) {
    if (code instanceof String c && !c.isBlank()) {
      codes.add(c);
    }
  }
}
