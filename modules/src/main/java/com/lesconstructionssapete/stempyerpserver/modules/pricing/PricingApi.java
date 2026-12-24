package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Public API of the pricing module (docs/ARCHITECTURE.md §32.3), published in
 * the ServiceRegistry: what products sell for on a date, the reason codes, and
 * what a user may take off a price (§32.7), read in the caller's transaction.
 * No permission is checked: the calling module checked its own.
 *
 * <pre>
 * Map&lt;Long, Price&gt; prices = pricing.prices(uow, rc.companyId(), productIds, invoiceDate);
 * </pre>
 */
public interface PricingApi {

  /**
   * The price of each product on {@code date}, in the product's currency. A
   * product with no dated price (one inserted without the API) is left out:
   * use its {@code unitAmount}. A date before a product's first price gets
   * that first price.
   */
  Map<Long, Price> prices(UnitOfWork uow, long companyId, Collection<Long> productIds, LocalDate date);

  /**
   * The lowest price of each product in effect on any day from {@code from}
   * to {@code to} (§33.10: a return without a receipt), in the product's
   * currency; its {@code since} the day that price started. A product with
   * no dated price is left out, as by {@link #prices}. Regular prices until
   * promotions (§32.6) bring sale prices.
   */
  Map<Long, Price> lowestPrices(UnitOfWork uow, long companyId, Collection<Long> productIds, LocalDate from,
      LocalDate to);

  /** The user's limits in the company: the highest of their enabled roles' (Limits). */
  Limits limits(UnitOfWork uow, long companyId, long userId);

  /** The company's live reason codes among {@code codes}, by code (disabled ones included). */
  Map<String, Reason> reasons(UnitOfWork uow, long companyId, Collection<String> codes);

  /** The company's enabled reason codes, by kind then code: what the till's pickers offer (§33.15 step 9g). */
  List<Reason> enabledReasons(UnitOfWork uow, long companyId);

  /**
   * A reason code (§32.5).
   *
   * @param glAccountId what a PAID_IN or PAID_OUT movement posts to; null: not set, or another kind
   */
  record Reason(String code, String name, ReasonKind kind, boolean isEnabled, Long glAccountId) {
  }

  /**
   * @param regularPrice the product's own price that day
   * @param since        the day that regular price started
   * @param source       what set it: INITIAL or PRICE_CHANGE
   * @param sourceId     the price change's id; null for INITIAL
   * @param unitPrice    what a line takes as its default: the regular price
   *                     until promotions (§32.6) bring sale prices
   */
  record Price(long productId, BigDecimal regularPrice, LocalDate since, PriceSource source, Long sourceId,
      BigDecimal unitPrice) {
  }

  /**
   * What a reason code explains (docs/ARCHITECTURE.md §32.5); the POS uses the
   * last seven (§33). PAST_PRICE: why a line takes the price of a past date
   * (§33.10, step 5c). ORDER_CANCEL: why lines of a customer order, or the
   * order, are cancelled (§33.15 step 9f1). PAID_IN, PAID_OUT: why cash goes in
   * or out of a drawer, and the account it posts to (step 9h).
   */
  enum ReasonKind {
    DISCOUNT, PRICE_OVERRIDE, RETURN, PAID_OUT, NO_SALE, VOID, PRICE_ADJUSTMENT, PAST_PRICE, ORDER_CANCEL,
    PAID_IN
  }

  /**
   * What a user may take off a price in a company (docs/ARCHITECTURE.md §32.7):
   * the highest of their roles' discount limits, every limit when one of their
   * roles gives every permission, none without a row. Percentages are of the
   * amount before the discount (a line's quantity x unit price; for the
   * document, the lines' amounts after their own discounts).
   */
  record Limits(boolean unlimited, BigDecimal maxLineDiscountPercent, BigDecimal maxDocumentDiscountPercent,
      boolean mayOverridePrice, BigDecimal maxPriceOverridePercent, boolean maySellBelowCost,
      boolean mayUseHistoricalPrice, boolean mayAdjustPrice) {

    /** No row for any of the user's roles. */
    public static final Limits NONE = new Limits(false, BigDecimal.ZERO, BigDecimal.ZERO, false, BigDecimal.ZERO,
        false, false, false);

    /** A role that gives every permission. */
    public static final Limits UNLIMITED = new Limits(true, BigDecimal.valueOf(100), BigDecimal.valueOf(100), true,
        BigDecimal.valueOf(100), true, true, true);

    /** What a change asks for, to be checked against a limit. */
    public enum Kind {
      /** A line's discount, in percent of its amount before it. */
      LINE_DISCOUNT,
      /** The document's discount, in percent of the lines' amounts. */
      DOCUMENT_DISCOUNT,
      /** A unit price other than the list price, in percent below it (negative: above it). */
      PRICE_OVERRIDE,
      /** A unit price, after the line's discount, below the product's unit cost. */
      BELOW_COST
    }

    /** Whether these limits allow {@code value} (a percentage; ignored for BELOW_COST). */
    public boolean covers(Kind kind, BigDecimal value) {
      if (unlimited) {
        return true;
      }
      return switch (kind) {
        case LINE_DISCOUNT -> value.compareTo(maxLineDiscountPercent) <= 0;
        case DOCUMENT_DISCOUNT -> value.compareTo(maxDocumentDiscountPercent) <= 0;
        case PRICE_OVERRIDE -> mayOverridePrice && value.compareTo(maxPriceOverridePercent) <= 0;
        case BELOW_COST -> maySellBelowCost;
      };
    }

    /** The limit an error names: the percentage, or null for what is only allowed or not. */
    public BigDecimal limit(Kind kind) {
      return switch (kind) {
        case LINE_DISCOUNT -> maxLineDiscountPercent;
        case DOCUMENT_DISCOUNT -> maxDocumentDiscountPercent;
        case PRICE_OVERRIDE -> mayOverridePrice ? maxPriceOverridePercent : null;
        case BELOW_COST -> null;
      };
    }

    /** The highest of several roles' limits: each percentage's maximum, each permission if any gives it. */
    public static Limits highest(Collection<Limits> all) {
      Limits out = NONE;
      for (Limits l : all) {
        if (l.unlimited) {
          return UNLIMITED;
        }
        out = new Limits(false, out.maxLineDiscountPercent.max(l.maxLineDiscountPercent),
            out.maxDocumentDiscountPercent.max(l.maxDocumentDiscountPercent),
            out.mayOverridePrice || l.mayOverridePrice,
            out.maxPriceOverridePercent.max(l.maxPriceOverridePercent),
            out.maySellBelowCost || l.maySellBelowCost, out.mayUseHistoricalPrice || l.mayUseHistoricalPrice,
            out.mayAdjustPrice || l.mayAdjustPrice);
      }
      return out;
    }
  }
}
