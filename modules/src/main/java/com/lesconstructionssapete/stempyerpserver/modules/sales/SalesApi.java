package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Public API of the sales module, published in the ServiceRegistry. Other
 * modules write to the sales register through it (docs/ARCHITECTURE.md
 * §28.12), in the transaction that completes what the entry records: the POS
 * at a transaction's completion (§33.15 step 4d). No permission is checked:
 * the caller checked its own. Entries are recorded as created by
 * {@code rc.userId()}.
 */
public interface SalesApi {

  /** One register entry, with what it posted; returns its id. */
  long register(UnitOfWork uow, RequestContext rc, RegisterEntry entry);

  /**
   * A sales register entry. Amounts in the base currency, converted as the GL
   * entry was, signed as the sale: a return's or credit note's below zero.
   *
   * @param customerOrderId the customer order it belongs to (§33.8), with its
   *                        number; null: none
   * @param siteId          where the sale was made; null: none (nothing moved)
   * @param staffId         the user who made it
   */
  record RegisterEntry(LocalDate entryDate, RegisterSourceType sourceType, long sourceId, String sourceNo,
      long customerId, Long customerOrderId, String customerOrderNo, Long siteId, Long staffId,
      RegisterAmounts amounts, List<RegisterLink> links) {

    public RegisterEntry {
      links = List.copyOf(links);
    }
  }

  /**
   * @param gross          the lines before discounts
   * @param discount       the lines' and the document's discounts
   * @param net            before tax
   * @param paid           the tenders taken less those refunded
   * @param onAccount      left owing (§33.6)
   */
  record RegisterAmounts(BigDecimal gross, BigDecimal discount, BigDecimal net, BigDecimal tax, BigDecimal total,
      BigDecimal depositTaken, BigDecimal depositApplied, BigDecimal paid, BigDecimal changeGiven,
      BigDecimal cashRounding, BigDecimal onAccount) {

    /** A sale left wholly owing: no deposit, nothing paid, the total on account. */
    public static RegisterAmounts onAccount(BigDecimal gross, BigDecimal discount, BigDecimal net, BigDecimal tax,
        BigDecimal total) {
      return new RegisterAmounts(gross, discount, net, tax, total, BigDecimal.ZERO, BigDecimal.ZERO,
          BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, total);
    }
  }

  /** What an entry posted: an invoice, a GL entry..., by its id and number. */
  record RegisterLink(RegisterLinkKind kind, long targetId, String targetNo) {
  }
}
