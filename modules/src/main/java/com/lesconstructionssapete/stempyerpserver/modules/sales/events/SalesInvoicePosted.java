package com.lesconstructionssapete.stempyerpserver.modules.sales.events;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.platform.events.DomainEvent;

/**
 * A sales invoice or credit note was posted (docs/ARCHITECTURE.md §28.5,
 * §28.7): published
 * synchronously in the posting transaction, after its journal entry. For the
 * modules after sales (AR open items, notifications through the outbox).
 *
 * @param kind              INVOICE or CREDIT_NOTE (a credit note's total is owed to the customer)
 * @param creditedInvoiceId the invoice a credit note credits; null otherwise
 * @param currencyCode      the invoice's currency; {@code total} is in it
 * @param baseTotal         the total in the company's base currency, as
 *                          posted to receivables
 */
public record SalesInvoicePosted(long companyId, long userId, long invoiceId, String kind, String invoiceNo, long customerId,
    Long creditedInvoiceId, LocalDate invoiceDate, LocalDate dueDate, String currencyCode, BigDecimal total,
    BigDecimal exchangeRate, BigDecimal baseTotal, long journalEntryId) implements DomainEvent {
}
