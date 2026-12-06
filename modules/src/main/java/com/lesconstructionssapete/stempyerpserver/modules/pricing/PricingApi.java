package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Public API of the pricing module (docs/ARCHITECTURE.md §32.3), published in
 * the ServiceRegistry: what products sell for on a date, read in the caller's
 * transaction. No permission is checked: the calling module checked its own.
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
   * @param regularPrice the product's own price that day
   * @param since        the day that regular price started
   * @param source       what set it: INITIAL or PRICE_CHANGE
   * @param sourceId     the price change's id; null for INITIAL
   * @param unitPrice    what a line takes as its default: the regular price
   *                     until promotions (§32.6) bring sale prices
   */
  record Price(long productId, BigDecimal regularPrice, LocalDate since, String source, Long sourceId,
      BigDecimal unitPrice) {
  }
}
