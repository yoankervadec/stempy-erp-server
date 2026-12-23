package com.lesconstructionssapete.stempyerpserver.modules.sales.events;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.platform.events.DomainEvent;

/**
 * Lines of a sales order made by a customer order were posted in the back
 * office (docs/ARCHITECTURE.md §33.8, §33.15 step 9e: a delivery), into
 * {@code invoiceId}: published synchronously in the posting's transaction,
 * after its register entry. The customer order's deposits applied to the
 * invoice are in the customer ledger already; the POS posts their GL entry
 * (from its deposits account to {@code receivablesAccountId}) and marks the
 * customer order's lines fulfilled. Not published for a pickup at the till,
 * whose completion does both itself.
 *
 * @param orderLineIds   the sales order lines posted
 * @param depositApplied in the base currency; zero when none
 */
public record CustomerOrderLinesPosted(long companyId, long userId, String requestId, long customerOrderId,
    long salesOrderId, String salesOrderNo, List<Long> orderLineIds, long invoiceId, String invoiceNo,
    LocalDate invoiceDate, long receivablesAccountId, BigDecimal depositApplied, boolean orderDone)
    implements DomainEvent {

  public CustomerOrderLinesPosted {
    orderLineIds = List.copyOf(orderLineIds);
  }
}
